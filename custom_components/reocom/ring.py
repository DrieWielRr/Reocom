"""What happens on a ring: snapshot, notification, event."""

from __future__ import annotations

import json
import logging
import time
from homeassistant.core import HomeAssistant
from homeassistant.config_entries import ConfigEntry

from .answered import start_ring
from .crypto import seal
from .snapshot import store_snapshot
from .quick import base_url, frigate_view, public_view
from .keys import PhoneKeys
from .const import (
    BAICHUAN_PORT,
    CONF_APP_PASSWORD,
    CONF_APP_USERNAME,
    CONF_HOST,
    CONF_PASSWORD,
    CONF_USERNAME,
    CONF_WEBHOOK_ID,
    APP_ACTIVITY,
    APP_PACKAGE,
    CONF_NAME,
    CONF_NOTIFY,
    CONF_RING_MODE,
    DEFAULT_RING_MODE,
    DOMAIN,
    EVENT_RING,
)

_LOGGER = logging.getLogger(__name__)


def intent_uri(*packages: str) -> str:
    """The link a notification opens: this app only, with the sealed package(s) attached ("blob", "blob1", ...)."""
    extras = ";".join(f"S.blob{'' if i == 0 else i}={package}" for i, package in enumerate(packages))
    return f"intent:#Intent;package={APP_PACKAGE};component={APP_ACTIVITY};{extras};end"


def phone_login(entry: ConfigEntry) -> tuple[str, str, str]:
    """The doorbell login the phones get: user, password and where it comes from ("app" user, or the "main" user of the setup).

    An app user set later under Configure wins over the one from the setup.
    """
    for source in (entry.options, entry.data):
        if source.get(CONF_APP_USERNAME) and source.get(CONF_APP_PASSWORD):
            return source[CONF_APP_USERNAME], source[CONF_APP_PASSWORD], "app"
    return entry.data[CONF_USERNAME], entry.data[CONF_PASSWORD], "main"


def build_package(hass: HomeAssistant, entry: ConfigEntry, ring: bool = False, ring_id: str = "") -> bytes:
    """What the app needs to know about this doorbell, as JSON; it is sealed per phone before it is sent.

    The camera user is the normal "app" user when one was set up, never the administrator. With `ring`, the app rings
    (sound, vibration, slide to answer) instead of opening the call at once.
    """
    user, password, _ = phone_login(entry)
    data = entry.data
    return json.dumps(
        {
            "v": 1,
            "doorbell": entry.entry_id,
            "name": data[CONF_NAME],
            "issued": int(time.time()),
            "ring": ring,
            "ringId": ring_id,  # which ring this is, for "answered"
            "camera": {"host": data[CONF_HOST], "port": BAICHUAN_PORT, "user": user, "password": password},
            "webhook": data[CONF_WEBHOOK_ID],
            "replies": [],
            # The quick options (how to draw them, not what they do) and where the app sends its encrypted messages.
            "buttons": public_view(entry),
            "ha": base_url(hass),
            "app": hass.data[DOMAIN]["app_webhook"],
            "frigate": frigate_view(entry),  # for the recording link in the app's history; null when not set
        },
        separators=(",", ":"),
    ).encode()


async def async_ring(hass: HomeAssistant, entry: ConfigEntry, kind: str) -> None:
    """Handle one ring of the doorbell of this entry."""
    name = entry.data[CONF_NAME]
    hass.bus.async_fire(EVENT_RING, {"doorbell": entry.entry_id, "name": name, "kind": kind})

    image = None
    data = await entry.runtime_data.async_snapshot()
    if data:
        # Kept in memory and shown from an address that needs a login: the Companion app sends its own.
        image = f"{store_snapshot(hass, entry.entry_id, data)}?t={int(time.time())}"

    package = build_package(hass, entry, ring=True, ring_id=start_ring(hass, entry))
    mode = entry.options.get(CONF_RING_MODE, DEFAULT_RING_MODE)
    keys: PhoneKeys = hass.data[DOMAIN]["keys"]
    for service in entry.options.get(CONF_NOTIFY, []):
        paired = keys.get(service)
        sealed = seal(paired[0], paired[1], package) if paired is not None else None
        sends = []
        if sealed is not None and mode in ("open_app", "both"):
            sends.append(direct_payload([sealed]))  # the app opens straight into the ring
        if sealed is None or mode in ("notify", "both"):
            payload = {
                "title": name,
                "message": "Someone is at the door",
                "data": {"tag": f"{DOMAIN}_{entry.entry_id}", "channel": "reocom_ring", "importance": "high", "ttl": 0, "priority": "high"},
            }
            if image:
                payload["data"]["image"] = image
            if sealed is not None:
                uri = intent_uri(sealed)
                payload["data"]["clickAction"] = uri
                payload["data"]["actions"] = [{"action": "URI", "title": "Answer", "uri": uri}]
            else:
                payload["message"] = "Someone is at the door. Pair this phone with Reocom to answer."
            sends.append(payload)
        for payload in sends:
            try:
                await hass.services.async_call("notify", service, payload, blocking=False)
            except Exception as err:  # noqa: BLE001 - one phone failing must not stop the others
                _LOGGER.warning("Could not notify %s: %s", service, err)


def direct_payload(packages: list[str]) -> dict:
    """The Home Assistant app's `command_activity`: it launches Reocom itself, with the sealed package(s) as extras.

    "blob:<value>:String,blob1:...": a name, the value, and its type (so a value is never taken for a number).
    Android lets only the person allow this, once, as "Display over other apps" for the Home Assistant app.
    """
    return {
        "message": "command_activity",
        "data": {
            "intent_package_name": APP_PACKAGE,
            "intent_class_name": f"{APP_PACKAGE}.CallActivity",
            "intent_action": "android.intent.action.MAIN",
            "intent_extras": ",".join(f"blob{'' if i == 0 else i}:{package}:String" for i, package in enumerate(packages)),
        },
    }


MAX_SENT = 10  # the app takes up to this many doorbells from one notification


async def async_send_doorbells(hass: HomeAssistant, services: list[str] | None = None, direct: bool = False) -> list[str]:
    """Send every doorbell to paired phones (all of them by default), so the app knows them without waiting for a ring.

    By default one notification per phone: a tap adds all the doorbells to the app and opens the first. With `direct`, the
    Home Assistant app launches Reocom itself (its `command_activity`), no tap needed; Android makes the person allow
    that once, as "Display over other apps" for the Home Assistant app. Returns the phones it went to.
    """
    keys: PhoneKeys = hass.data[DOMAIN]["keys"]
    entries = hass.config_entries.async_loaded_entries(DOMAIN)[:MAX_SENT]
    sent: list[str] = []
    for service in services if services is not None else sorted(keys.paired()):
        paired = keys.get(service)
        if paired is None or not entries:
            continue
        packages = [seal(paired[0], paired[1], build_package(hass, entry)) for entry in entries]
        if direct:
            payload = direct_payload(packages)
        else:
            uri = intent_uri(*packages)
            payload = {
                "title": "Reocom",
                "message": "Tap to add your doorbells to this phone.",
                "data": {"tag": f"{DOMAIN}_doorbells", "clickAction": uri, "actions": [{"action": "URI", "title": "Add doorbells", "uri": uri}]},
            }
        try:
            await hass.services.async_call("notify", service, payload, blocking=False)
        except Exception as err:  # noqa: BLE001 - one phone failing must not stop the others
            _LOGGER.warning("Could not notify %s: %s", service, err)
            continue
        sent.append(service)
    return sent
