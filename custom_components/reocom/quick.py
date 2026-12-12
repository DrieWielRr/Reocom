"""The quick options: shortcuts a person picks on the ringing screen, such as opening the gate or playing a reply.

The app never says what to do, only "option 2 was pressed": what that does is kept here, in the doorbell's options.
"""

from __future__ import annotations

import logging
import time
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import Context, HomeAssistant
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.network import NoURLAvailableError, get_url
from homeassistant.helpers.script import Script

from .const import CONF_CHANNEL, CONF_FRIGATE_CAMERA, CONF_FRIGATE_URL, CONF_QUICK, DOMAIN

_LOGGER = logging.getLogger(__name__)

EVENT_BUTTON = "reocom_button"


def options_of(entry: ConfigEntry) -> list[dict[str, Any]]:
    return list(entry.options.get(CONF_QUICK, []))


def public_view(entry: ConfigEntry) -> list[dict[str, Any]]:
    """What the phone is told about the options: how to draw them, never what they do. `speaker`: it plays on the doorbell's speaker,
    which the doorbell only does while no talk channel is open, so the app lets go of its own first."""
    return [{"id": o["id"], "label": o["label"], "icon": o["icon"], "hold": bool(o.get("hold")), "speaker": o["type"] == "reply"} for o in options_of(entry)]


def normalize_url(url: str) -> str:
    """An address as people type it ("frigate.local:5000") made into a web address; empty when there is nothing."""
    url = url.strip().rstrip("/")
    if any(c.isspace() for c in url):
        return ""  # not an address
    if url and not url.startswith(("http://", "https://")):
        url = f"http://{url}"
    return url


def frigate_view(entry: ConfigEntry) -> dict[str, str] | None:
    """Where the app can find the recording around a ring: Frigate's address and this camera's name there, if both are set."""
    url = normalize_url(str(entry.options.get(CONF_FRIGATE_URL, "")))
    camera = str(entry.options.get(CONF_FRIGATE_CAMERA, "")).strip()
    if not url or not camera:
        return None
    return {"url": url, "camera": camera}


def base_url(hass: HomeAssistant) -> str:
    """The address the phone reaches Home Assistant on, from home or over the VPN: the internal one when there is one."""
    try:
        return get_url(hass, allow_external=True, prefer_external=False, allow_cloud=False)
    except NoURLAvailableError:
        return ""


async def async_run(hass: HomeAssistant, entry: ConfigEntry, option_id: int) -> bool:
    """Do what option `option_id` of this doorbell stands for. False when there is no such option."""
    option = next((o for o in options_of(entry) if o["id"] == option_id), None)
    if option is None:
        return False
    hass.bus.async_fire(EVENT_BUTTON, {"doorbell": entry.entry_id, "button": option_id, "label": option["label"]})
    if option["type"] == "reply":
        await entry.runtime_data.api.play_quick_reply(entry.data[CONF_CHANNEL], int(option["reply"]))
    else:
        script = Script(hass, cv.SCRIPT_SCHEMA(option["action"]), f"Reocom {option['label']}", DOMAIN)
        await script.async_run(context=Context())
    return True


class Seen:
    """Message ids already used, for a while: a recorded message sent again does nothing."""

    def __init__(self) -> None:
        self._ids: dict[str, float] = {}

    def fresh(self, message_id: str, keep: int) -> bool:
        now = time.time()
        self._ids = {i: t for i, t in self._ids.items() if now - t < keep}
        if message_id in self._ids:
            return False
        self._ids[message_id] = now
        return True
