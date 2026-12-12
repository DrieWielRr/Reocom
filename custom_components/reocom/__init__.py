"""Reocom: answer a Reolink video doorbell from an Android phone."""

from __future__ import annotations

import logging

from aiohttp import web
from homeassistant.components import webhook
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant, ServiceCall
from homeassistant.exceptions import ServiceValidationError
from homeassistant.helpers import config_validation as cv
import voluptuous as vol

from pathlib import Path

from .const import CONF_NAME, CONF_WEBHOOK_ID, DOMAIN, PLATFORMS, RING_EVENTS, SNAPSHOT_DIR
from .answered import track_sensor
from .app_channel import async_setup_app_channel
from .common import DoorbellReply, parse_alarm
from .coordinator import ReocomCoordinator
from .issues import remove_login_issue, update_login_issue
from .keys import PhoneKeys
from .ring import async_ring, async_send_doorbells
from .snapshot import SnapshotView

_LOGGER = logging.getLogger(__name__)

SERVICE_TEST_RING = "test_ring"
SERVICE_SEND_DOORBELLS = "send_doorbells"
CONFIG_SCHEMA = cv.config_entry_only_config_schema(DOMAIN)


async def async_setup(hass: HomeAssistant, config: dict) -> bool:
    keys = PhoneKeys(hass)
    await keys.async_load()
    hass.data[DOMAIN] = {"keys": keys}
    hass.data[DOMAIN]["app_webhook"] = await async_setup_app_channel(hass)
    try:
        hass.http.register_view(SnapshotView())
    except RuntimeError as err:  # a router that was frozen before this was set up: only the notification's picture is lost
        _LOGGER.warning("The snapshot address could not be registered, notifications will not show the picture: %s", err)

    async def handle_test_ring(call: ServiceCall) -> None:
        entries = hass.config_entries.async_loaded_entries(DOMAIN)
        wanted = call.data.get("doorbell")
        chosen = [e for e in entries if wanted in (None, e.entry_id, e.title)]
        if not chosen:
            raise ServiceValidationError("No such doorbell")
        for entry in chosen:
            await async_ring(hass, entry, "TEST")

    async def handle_send_doorbells(call: ServiceCall) -> None:
        phone = call.data.get("phone")
        if not await async_send_doorbells(hass, [phone] if phone else None, direct=call.data.get("open_app", False)):
            raise ServiceValidationError("No paired phone to send the doorbells to")

    hass.services.async_register(DOMAIN, SERVICE_SEND_DOORBELLS, handle_send_doorbells, vol.Schema({vol.Optional("phone"): cv.string, vol.Optional("open_app", default=False): cv.boolean}))
    hass.services.async_register(DOMAIN, SERVICE_TEST_RING, handle_test_ring, vol.Schema({vol.Optional("doorbell"): cv.string}))
    return True


type ReocomConfigEntry = ConfigEntry[ReocomCoordinator]


async def async_setup_entry(hass: HomeAssistant, entry: ReocomConfigEntry) -> bool:
    coordinator = ReocomCoordinator(hass, entry)
    await coordinator.async_config_entry_first_refresh()  # not ready yet: Home Assistant tries again
    entry.runtime_data = coordinator

    async def handle_webhook(hass: HomeAssistant, webhook_id: str, request: web.Request) -> web.Response:
        body = await request.text()
        # What the doorbell sends, for finding problems: only shown when this integration's debug logging is on.
        _LOGGER.debug("Webhook %s: %s %s query=%r type=%s body=%r", entry.data[CONF_NAME], request.method, request.path, request.query_string, request.content_type, body[:500])
        if (alarm := parse_alarm(body)) is not None:
            coordinator.alarm(alarm)
            kind = str(alarm["type"]).upper()
            if kind in RING_EVENTS:
                hass.async_create_task(async_ring(hass, entry, kind))
        return DoorbellReply()

    webhook.async_register(hass, DOMAIN, entry.data[CONF_NAME], entry.data[CONF_WEBHOOK_ID], handle_webhook, local_only=True)
    track_sensor(hass, entry)
    update_login_issue(hass, entry, bool(coordinator.api.is_admin))
    # Older versions wrote the snapshot to www/reocom, where anyone could fetch it: take that file away.
    await hass.async_add_executor_job(_remove_snapshot, Path(hass.config.path("www", SNAPSHOT_DIR, f"{entry.entry_id}.jpg")))
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    entry.async_on_unload(entry.add_update_listener(_reload))
    return True


async def _reload(hass: HomeAssistant, entry: ConfigEntry) -> None:
    await hass.config_entries.async_reload(entry.entry_id)


async def async_unload_entry(hass: HomeAssistant, entry: ReocomConfigEntry) -> bool:
    webhook.async_unregister(hass, entry.data[CONF_WEBHOOK_ID])
    unloaded = await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
    if unloaded:
        await entry.runtime_data.async_close()
    return unloaded


def _remove_snapshot(path: Path) -> None:
    path.unlink(missing_ok=True)
    try:
        path.parent.rmdir()  # the folder goes too, when this was the last doorbell's picture
    except OSError:
        pass  # not empty, or already gone


async def async_remove_entry(hass: HomeAssistant, entry: ReocomConfigEntry) -> None:
    """The doorbell is deleted: take away what it left behind (its snapshot, and what it remembers of its last ring)."""
    hass.data.get(DOMAIN, {}).get("rings", {}).pop(entry.entry_id, None)
    hass.data.get(DOMAIN, {}).get("snapshots", {}).pop(entry.entry_id, None)
    remove_login_issue(hass, entry)
    await hass.async_add_executor_job(_remove_snapshot, Path(hass.config.path("www", SNAPSHOT_DIR, f"{entry.entry_id}.jpg")))
