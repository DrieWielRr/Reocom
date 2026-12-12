#!/usr/bin/env python3
"""Writes the app's illustrations: SVG files (docs/art, animated when opened in a browser) and the Android
resources (vector drawables, animated vector drawables, animators). One set of shapes feeds all of them, so
they cannot drift apart. Run from the repository root:

    python3 docs/art/make_art.py
"""
import math
from pathlib import Path

GREY = "#9AA0A6"
BLUE = "#64B5F6"
RED = "#EF5350"
LIGHT = "#E8EAED"
WIDTH = 6

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / "android/app/src/main/res"


def rrect(x, y, w, h, r):
    return (f"M{x + r},{y} H{x + w - r} A{r},{r} 0 0 1 {x + w},{y + r} V{y + h - r} A{r},{r} 0 0 1 {x + w - r},{y + h} "
            f"H{x + r} A{r},{r} 0 0 1 {x},{y + h - r} V{y + r} A{r},{r} 0 0 1 {x + r},{y} Z")


def circle(cx, cy, r):
    return f"M{cx - r},{cy} A{r},{r} 0 1 0 {cx + r},{cy} A{r},{r} 0 1 0 {cx - r},{cy} Z"


def arc_up(cx, cy, r):
    """The upper quarter of a circle, like one bar of a signal icon."""
    d = round(r * math.sqrt(0.5), 2)
    return f"M{round(cx - d, 2)},{round(cy - d, 2)} A{r},{r} 0 0 1 {round(cx + d, 2)},{round(cy - d, 2)}"


def gear(cx, cy, outer, root, teeth, hole):
    """A gear outline: teeth around a root circle, and a round hole."""
    step = 2 * math.pi / teeth
    pts = []
    for i in range(teeth):
        a = i * step
        for da, r in ((-0.22, root), (-0.13, outer), (0.13, outer), (0.22, root)):  # fractions of the tooth pitch
            pts.append((cx + r * math.cos(a + da * step), cy + r * math.sin(a + da * step)))
    d = f"M{pts[0][0]:.2f},{pts[0][1]:.2f}"
    for i in range(1, len(pts)):
        # Along the root circle between two teeth, along straight sides on a tooth.
        if i % 4 == 0:
            d += f" A{root},{root} 0 0 1 {pts[i][0]:.2f},{pts[i][1]:.2f}"
        else:
            d += f" L{pts[i][0]:.2f},{pts[i][1]:.2f}"
    d += f" A{root},{root} 0 0 1 {pts[0][0]:.2f},{pts[0][1]:.2f} Z"
    return d + " " + circle(cx, cy, hole)


# A shape is (name, path data, colour); a name lets an animation find it. A group has a pivot to scale around.
DOORBELL = [("body", rrect(78, 36, 64, 132, 16), GREY), ("lens", circle(110, 76, 14), GREY), ("button", circle(110, 132, 9), GREY)]

ART = {
    # No camera yet: the doorbell with a plus badge that pulses.
    "no_camera": {
        "shapes": DOORBELL,
        "groups": [("badge", (170, 168), [("badge_ring", circle(170, 168, 28), BLUE), ("badge_plus", "M170,154 V182 M156,168 H184", BLUE)])],
        "animations": [("badge", "scale", 0.0)],
    },
    # Lost the camera or the network: a signal icon whose bars fade in turn, crossed out.
    "disconnected": {
        "shapes": DOORBELL + [("arc1", arc_up(180, 84, 12), GREY), ("arc2", arc_up(180, 84, 24), GREY), ("arc3", arc_up(180, 84, 36), GREY),
                              ("dot", circle(180, 84, 3), GREY), ("slash", "M156,40 L204,100", RED)],
        "groups": [],
        "animations": [("arc1", "fade", 0.0), ("arc2", "fade", 0.25), ("arc3", "fade", 0.5)],
    },
}


def svg_shape(name, d, colour, animated):
    extra = ' class="fade" style="animation-delay:%ss"' % {"arc1": 0, "arc2": 0.25, "arc3": 0.5}[name] if animated == "fade" else ""
    return f'<path id="{name}" d="{d}" stroke="{colour}"{extra}/>'


def write_svg(name, art):
    fades = {n for n, kind, _ in art["animations"] if kind == "fade"}
    lines = []
    for n, d, c in art["shapes"]:
        lines.append("  " + svg_shape(n, d, c, "fade" if n in fades else None))
    for gname, (px, py), members in art["groups"]:
        lines.append(f'  <g id="{gname}" class="pulse" style="transform-origin:{px}px {py}px">')
        lines += [f'    <path id="{n}" d="{d}" stroke="{c}"/>' for n, d, c in members]
        lines.append("  </g>")
    style = ("  <style>\n    .fade { animation: fade 1.5s ease-in-out infinite; }\n"
             "    .pulse { animation: pulse 1.6s ease-in-out infinite; }\n"
             "    @keyframes fade { 0%,100% { stroke-opacity: 1 } 50% { stroke-opacity: .15 } }\n"
             "    @keyframes pulse { 0%,100% { transform: scale(1) } 50% { transform: scale(1.14) } }\n"
             "    @media (prefers-reduced-motion: reduce) { .fade, .pulse { animation: none } }\n  </style>\n")
    body = "\n".join(lines)
    (ROOT / "docs/art" / f"{name}.svg").write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 220 220" width="220" height="220" fill="none" '
        f'stroke-width="{WIDTH}" stroke-linecap="round" stroke-linejoin="round">\n{style}{body}\n</svg>\n')


def vpath(n, d, c, width=WIDTH, indent="    "):
    return (f'{indent}<path android:name="{n}" android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{width}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>')


def write_android(name, art):
    out = []
    for n, d, c in art["shapes"]:
        out.append(vpath(n, d, c))
    for gname, (px, py), members in art["groups"]:
        out.append(f'    <group android:name="{gname}" android:pivotX="{px}" android:pivotY="{py}">')
        out += [vpath(n, d, c, indent="      ") for n, d, c in members]
        out.append("    </group>")
    (RES / "drawable" / f"art_{name}.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="220dp" android:height="220dp" android:viewportWidth="220" android:viewportHeight="220">\n'
        + "\n".join(out) + "\n</vector>\n")

    # The animated version, with one animator per moving part.
    targets = []
    (RES / "animator").mkdir(exist_ok=True)
    for target, kind, offset in art["animations"]:
        if kind == "fade":
            file = f"art_{name}_{target}"
            (RES / "animator" / f"{file}.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n<objectAnimator xmlns:android="http://schemas.android.com/apk/res/android"\n'
                f'    android:propertyName="strokeAlpha" android:valueFrom="1" android:valueTo="0.15" android:valueType="floatType"\n'
                f'    android:duration="750" android:startOffset="{int(offset * 1000)}" android:repeatCount="-1" android:repeatMode="reverse"\n'
                '    android:interpolator="@android:interpolator/accelerate_decelerate" />\n')
            targets.append((target, file))
        else:  # a pulse: scale about the group's pivot, x and y together
            file = f"art_{name}_{target}"
            (RES / "animator" / f"{file}.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n<set xmlns:android="http://schemas.android.com/apk/res/android"\n'
                '    android:ordering="together">\n'
                '    <objectAnimator android:propertyName="scaleX" android:valueFrom="1" android:valueTo="1.14" android:valueType="floatType"\n'
                '        android:duration="800" android:repeatCount="-1" android:repeatMode="reverse" android:interpolator="@android:interpolator/accelerate_decelerate" />\n'
                '    <objectAnimator android:propertyName="scaleY" android:valueFrom="1" android:valueTo="1.14" android:valueType="floatType"\n'
                '        android:duration="800" android:repeatCount="-1" android:repeatMode="reverse" android:interpolator="@android:interpolator/accelerate_decelerate" />\n'
                '</set>\n')
            targets.append((target, file))
    (RES / "drawable" / f"art_{name}_anim.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:drawable="@drawable/art_{name}">\n'
        + "".join(f'    <target android:name="{t}" android:animation="@animator/{f}" />\n' for t, f in targets)
        + "</animated-vector>\n")


def write_gear():
    """The settings icon: a gear outline on a 24 unit grid, light, for the dark header bar."""
    d = gear(12, 12, 10.0, 7.9, 8, 3.1)
    (RES / "drawable" / "ic_settings.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
        f'    <path android:pathData="{d}" android:strokeColor="{LIGHT}" android:strokeWidth="1.8" android:strokeLineJoin="round" '
        'android:strokeLineCap="round" android:fillColor="#00000000"/>\n</vector>\n')
    (ROOT / "docs/art/settings.svg").write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="96" height="96" fill="none" stroke="{GREY}" '
        f'stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round">\n  <path d="{d}"/>\n</svg>\n')


def write_mic():
    """The microphone states for the status strip: connected (green), connecting (amber, the app pulses it), disconnected (crossed out)."""
    shapes = [
        "M12,2.5 A3.5,3.5 0 0 1 15.5,6 V11 A3.5,3.5 0 0 1 8.5,11 V6 A3.5,3.5 0 0 1 12,2.5 Z",
        "M5.5,11 A6.5,6.5 0 0 0 18.5,11",
        "M12,17.5 V21.5 M8.5,21.5 H15.5",
    ]
    states = {"on": [(d, "#66BB6A") for d in shapes], "connecting": [(d, "#FFB74D") for d in shapes],
              "off": [(d, GREY) for d in shapes] + [("M4,3.5 L20,20.5", RED)]}
    for name, parts in states.items():
        paths = "\n".join(f'    <path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="1.8" android:strokeLineCap="round" '
                          f'android:strokeLineJoin="round" android:fillColor="#00000000"/>' for d, c in parts)
        (RES / "drawable" / f"ic_mic_{name}.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n' + paths + "\n</vector>\n")
        svg_paths = "\n".join(f'  <path d="{d}" stroke="{c}"/>' for d, c in parts)
        (ROOT / "docs/art" / f"mic_{name}.svg").write_text(
            '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="96" height="96" fill="none" stroke-width="1.8" '
            f'stroke-linecap="round" stroke-linejoin="round">\n{svg_paths}\n</svg>\n')


HA_BLUE = "#03A9F4"


def write_logo():
    """The app's logo: a doorbell camera with a microphone button and sound waves, in the flat filled style of the
    Material Design Icons that Home Assistant uses. White on Home Assistant's blue; as an adaptive icon for Android
    (with a one-colour layer for themed icons) and as an SVG."""
    # Drawn on a 24 grid. The body has holes (evenodd): a lens and a microphone button.
    body = (rrect(3, 2, 11, 20, 3) + " " + circle(8.5, 7.5, 3.3) + " " + circle(8.5, 16.2, 1.9))
    lens = circle(8.5, 7.5, 1.4)
    waves = ["M17.2,8.6 A5.2,5.2 0 0 1 17.2,15.4", "M20.1,5.4 A9.2,9.2 0 0 1 20.1,18.6"]

    def foreground(color):
        wave_paths = "\n".join(f'        <path android:pathData="{w}" android:strokeColor="{color}" android:strokeWidth="1.9" android:strokeLineCap="round" android:fillColor="#00000000"/>' for w in waves)
        return ('<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
                '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
                '    <group android:translateX="21.4" android:translateY="21" android:scaleX="2.75" android:scaleY="2.75">\n'
                f'        <path android:pathData="{body}" android:fillColor="{color}" android:fillType="evenOdd"/>\n'
                f'        <path android:pathData="{lens}" android:fillColor="{color}"/>\n{wave_paths}\n'
                '    </group>\n</vector>\n')

    (RES / "drawable" / "ic_launcher_foreground.xml").write_text(foreground("#FFFFFF"))
    (RES / "drawable" / "ic_launcher_monochrome.xml").write_text(foreground("#000000"))
    (RES / "values" / "ic_launcher_background.xml").write_text(
        f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">{HA_BLUE}</color>\n</resources>\n')
    (RES / "mipmap-anydpi-v26").mkdir(exist_ok=True)
    for name in ("ic_launcher", "ic_launcher_round"):
        (RES / "mipmap-anydpi-v26" / f"{name}.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@color/ic_launcher_background"/>\n'
            '    <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n'
            '    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>\n</adaptive-icon>\n')
    wave_svg = "\n".join(f'    <path d="{w}" stroke="#fff" stroke-width="1.9" stroke-linecap="round" fill="none"/>' for w in waves)
    (ROOT / "docs/art" / "logo.svg").write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="512" height="512">\n'
        f'  <rect width="108" height="108" rx="24" fill="{HA_BLUE}"/>\n'
        '  <g transform="translate(21.4 21) scale(2.75)">\n'
        f'    <path d="{body}" fill="#fff" fill-rule="evenodd"/>\n    <path d="{lens}" fill="#fff"/>\n{wave_svg}\n  </g>\n</svg>\n')


def write_ui_icons():
    """The icon set of the app's screens: 24 unit grid, light outlines, written as vector drawables and SVG."""
    icons = {
        "ic_close": ["M6,6 L18,18 M18,6 L6,18"],
        "ic_back": ["M15,5 L8,12 L15,19"],
        "ic_chevron": ["M9,5 L16,12 L9,19"],
        "ic_info": [circle(12, 12, 9), "M12,11 V17", "M12,7.4 V7.5"],
        "ic_download": ["M12,4 V15 M7,11 L12,16 L17,11", "M5,20 H19"],
        "ic_check": ["M5,12.5 L10,17.5 L19,7"],
        "ic_plus": ["M12,5 V19 M5,12 H19"],
        "ic_speaker": ["M4,9.5 H8 L13,5.5 V18.5 L8,14.5 H4 Z", "M16,9.5 A3.5,3.5 0 0 1 16,14.5", "M18.6,6.8 A7.5,7.5 0 0 1 18.6,17.2"],
        "ic_earpiece": ["M5,4 H9 L11,9 L8.6,10.6 A11,11 0 0 0 13.4,15.4 L15,13 L20,15 V19 A1,1 0 0 1 19,20 C10,20 4,14 4,5 A1,1 0 0 1 5,4 Z"],
        "ic_mic_white": [
            "M12,2.5 A3.5,3.5 0 0 1 15.5,6 V11 A3.5,3.5 0 0 1 8.5,11 V6 A3.5,3.5 0 0 1 12,2.5 Z",
            "M5.5,11 A6.5,6.5 0 0 0 18.5,11", "M12,17.5 V21.5 M8.5,21.5 H15.5"],
        "ic_trash": ["M5,7 H19", "M9,7 V4.5 H15 V7", "M7,7 L8,20 H16 L17,7", "M10,11 V16 M14,11 V16"],
        # The quick options: what Home Assistant can be asked to do from the ringing screen.
        "ic_q_gate": ["M4,4 V20", "M20,4 V20", "M4,8 H20", "M4,15 H20", "M4,8 L20,15"],
        "ic_q_light": ["M12,3 A6,6 0 0 1 16,13.5 C15.2,14.4 15,15.2 15,16.5 H9 C9,15.2 8.8,14.4 8,13.5 A6,6 0 0 1 12,3 Z", "M9.5,19 H14.5", "M10.5,21.5 H13.5"],
        "ic_q_lock": ["M6,11 H18 V20 H6 Z", "M8.5,11 V8 A3.5,3.5 0 0 1 15.5,8 V11", "M12,15 V16.5"],
        "ic_q_door": ["M6,3 H18 V21 H6 Z", "M14.8,12 V12.1"],
        "ic_q_reply": ["M4,5 H20 V16 H12.5 L8,20 V16 H4 Z", "M8,9.5 H16", "M8,12.5 H13"],
        "ic_q_bell": ["M6,16 V11 A6,6 0 0 1 18,11 V16 L20,18 H4 Z", "M10,21 H14"],
        "ic_q_power": ["M12,3 V12", "M7,6.6 A8,8 0 1 0 17,6.6"],
        "ic_q_garage": ["M3,20 V8.5 L12,3.5 L21,8.5 V20", "M7,20 V12 H17 V20", "M7,15 H17"],
        "ic_bolt": ["M13,2.5 L5.5,13 H11 L10,21.5 L18.5,10.5 H13 Z"],
        "ic_link": ["M10,14 A4,4 0 0 0 15.5,14.5 L18,12 A4,4 0 0 0 12.5,6.5 L11.3,7.7", "M14,10 A4,4 0 0 0 8.5,9.5 L6,12 A4,4 0 0 0 11.5,17.5 L12.7,16.3"],
    }
    for name, shapes in icons.items():
        paths = "\n".join(f'    <path android:pathData="{d}" android:strokeColor="{LIGHT}" android:strokeWidth="1.8" android:strokeLineCap="round" '
                          f'android:strokeLineJoin="round" android:fillColor="#00000000"/>' for d in shapes)
        (RES / "drawable" / f"{name}.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n' + paths + "\n</vector>\n")


for art_name, art in ART.items():
    write_svg(art_name, art)
    write_android(art_name, art)
    print("wrote", art_name)
write_gear()
write_mic()
write_ui_icons()
write_logo()
print("wrote settings and microphone icons")
