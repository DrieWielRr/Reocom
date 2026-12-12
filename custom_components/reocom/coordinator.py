"""One open session to the doorbell, read now and then, and told about alarms as they happen."""

from __future__ import annotations

import logging
from collections.abc import Callable
from datetime import timedelta

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import CALLBACK_TYPE, HomeAssistant, callback
from homeassistant.helpers.event import async_call_later
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator, UpdateFailed
from reolink_aio.exceptions import ReolinkError

from .const import (
    CONF_CHANNEL,
    CONF_HOST,
    CONF_NAME,
    CONF_PASSWORD,
    CONF_PORT,
    CONF_SCAN_INTERVAL,
    CONF_USERNAME,
    DEFAULT_SCAN_INTERVAL,
    DOMAIN,
    MOTION_HOLD,
    RING_EVENTS,
    VISITOR_HOLD,
)
from .doorbell import create_host

_LOGGER = logging.getLogger(__name__)


class ReocomCoordinator(DataUpdateCoordinator[None]):
    """The doorbell's settings, read every few seconds; the data itself lives in `api`."""

    config_entry: ConfigEntry

    def __init__(self, hass: HomeAssistant, entry: ConfigEntry) -> None:
        interval = entry.options.get(CONF_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL)
        super().__init__(hass, _LOGGER, config_entry=entry, name=f"{DOMAIN} {entry.data[CONF_NAME]}", update_interval=timedelta(seconds=interval))
        self.channel: int = entry.data[CONF_CHANNEL]
        self.api = create_host(hass, entry.data[CONF_HOST], entry.data[CONF_PORT], entry.data[CONF_USERNAME], entry.data[CONF_PASSWORD])
        # Alarms arrive by webhook, not by reading: each one holds its sensor on for a while.
        self.active: set[str] = set()
        self.messages: dict[str, str] = {}
        self.new_alarm_listeners: list[Callable[[dict], None]] = []
        self._timers: dict[str, CALLBACK_TYPE] = {}

    async def _async_setup(self) -> None:
        try:
            await self.api.get_host_data()
        except ReolinkError as err:
            raise UpdateFailed(f"The doorbell did not answer: {err}") from err

    async def _async_update_data(self) -> None:
        try:
            await self.api.get_states()
        except ReolinkError as err:
            raise UpdateFailed(f"The doorbell did not answer: {err}") from err

    async def async_snapshot(self) -> bytes | None:
        """One JPEG from the open session, or None; a missing picture must not stop a ring."""
        try:
            return await self.api.get_snapshot(self.channel)
        except Exception as err:  # noqa: BLE001
            _LOGGER.warning("No snapshot: %s", err)
            return None

    @callback
    def alarm(self, alarm: dict) -> None:
        """An alarm came in from the doorbell: a visitor, or something it detected."""
        kind = str(alarm["type"]).upper()
        if kind in RING_EVENTS and kind != "VISITOR":
            return  # the test message: it rings, but sets no sensor
        self.messages[kind] = str(alarm.get("message") or "")
        self._hold(kind, VISITOR_HOLD if kind == "VISITOR" else MOTION_HOLD)
        for listener in self.new_alarm_listeners:
            listener(alarm)  # a type seen for the first time gets its sensor
        self.async_update_listeners()

    def _hold(self, kind: str, seconds: int) -> None:
        if (timer := self._timers.pop(kind, None)) is not None:
            timer()
        self.active.add(kind)

        @callback
        def off(_now) -> None:
            self._timers.pop(kind, None)
            self.active.discard(kind)
            self.async_update_listeners()

        self._timers[kind] = async_call_later(self.hass, seconds, off)

    async def async_close(self) -> None:
        for timer in self._timers.values():
            timer()
        self._timers.clear()
        try:
            await self.api.logout()
        except Exception:  # noqa: BLE001 - already gone
            pass
