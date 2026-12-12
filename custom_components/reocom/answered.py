"""Who answered: one ring has one answer. Whoever answers first (a phone, or a door sensor) silences the others.

Home Assistant remembers the latest ring of each doorbell with a random id that travels in the package to the phones. A phone
tells it "answered" (sealed, like all of the app's messages) and the ringing phones ask it every moment "answered yet?".
"""

from __future__ import annotations

import secrets
import time

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import Event, EventStateChangedData, HomeAssistant, callback
from homeassistant.helpers.event import async_track_state_change_event

from .const import CONF_ANSWERED, DOMAIN, EVENT_ANSWERED, RING_ACTIVE

ANSWERED_STATES = ("on", "open")


def _rings(hass: HomeAssistant) -> dict[str, dict]:
    return hass.data[DOMAIN].setdefault("rings", {})


def start_ring(hass: HomeAssistant, entry: ConfigEntry) -> str:
    """A new ring of this doorbell: its id, for the packages."""
    ring_id = secrets.token_hex(6)
    _rings(hass)[entry.entry_id] = {"id": ring_id, "t": time.time(), "answered": False}
    return ring_id


@callback
def mark_answered(hass: HomeAssistant, entry: ConfigEntry, ring_id: str | None, by: str) -> bool:
    """The latest ring of this doorbell is answered (when `ring_id` is given it must be that ring). False if there is no such ring."""
    ring = _rings(hass).get(entry.entry_id)
    if ring is None or time.time() - ring["t"] > RING_ACTIVE or (ring_id and ring_id != ring["id"]):
        return False
    if not ring["answered"]:
        ring["answered"] = True
        hass.bus.async_fire(EVENT_ANSWERED, {"doorbell": entry.entry_id, "name": entry.title, "by": by})
    return True


def is_answered(hass: HomeAssistant, entry: ConfigEntry, ring_id: str) -> bool:
    ring = _rings(hass).get(entry.entry_id)
    return ring is not None and ring["id"] == ring_id and ring["answered"]


def track_sensor(hass: HomeAssistant, entry: ConfigEntry) -> None:
    """When the doorbell has an "answered" sensor, turning on answers the ring that is going on."""
    entity = entry.options.get(CONF_ANSWERED)
    if not entity:
        return

    @callback
    def changed(event: Event[EventStateChangedData]) -> None:
        new, old = event.data["new_state"], event.data["old_state"]
        if new is not None and new.state in ANSWERED_STATES and (old is None or old.state not in ANSWERED_STATES):
            mark_answered(hass, entry, None, "sensor")

    entry.async_on_unload(async_track_state_change_event(hass, [entity], changed))
