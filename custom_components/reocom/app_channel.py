"""The way back from the app: encrypted messages ("option 2 was pressed") that Home Assistant checks and carries out.

The app posts a sealed package, made with the key it shares with Home Assistant, to a webhook only the paired phones
know. A message is only acted on when it can be opened with that phone's key, is recent, and has not been seen before.
"""

from __future__ import annotations

import json
import logging
import secrets
import time

from aiohttp import web
from homeassistant.components import webhook
from homeassistant.core import HomeAssistant
from homeassistant.helpers.storage import Store

from .answered import is_answered, mark_answered
from .const import APP_MESSAGE_WINDOW, APP_NONCE_KEEP, DOMAIN
from .crypto import SealError, open_package, package_phone_id
from .quick import Seen, async_run

_LOGGER = logging.getLogger(__name__)


async def async_setup_app_channel(hass: HomeAssistant) -> str:
    """Registers the webhook for the app's messages; returns its id, which goes to the phones in their packages."""
    store: Store[dict] = Store(hass, 1, f"{DOMAIN}.app")
    webhook_id = (await store.async_load() or {}).get("webhook_id")
    if not webhook_id:
        webhook_id = secrets.token_hex(24)
        await store.async_save({"webhook_id": webhook_id})
    seen = Seen()

    async def handle(hass: HomeAssistant, _id: str, request: web.Request) -> web.Response:
        text = (await request.text()).strip()
        try:
            phone = hass.data[DOMAIN]["keys"].find(package_phone_id(text))
            if phone is None:
                return web.json_response({"ok": False, "error": "unknown phone"}, status=401)
            message = json.loads(open_package(phone[1], text))
        except (SealError, ValueError, KeyError):
            return web.json_response({"ok": False, "error": "not readable"}, status=400)

        # Recent, and never seen before: an old or copied message does nothing.
        if abs(time.time() - float(message.get("t", 0))) > APP_MESSAGE_WINDOW:
            return web.json_response({"ok": False, "error": "too old"}, status=400)
        if not seen.fresh(str(message.get("n", "")), APP_NONCE_KEEP) or not message.get("n"):
            return web.json_response({"ok": False, "error": "seen before"}, status=400)

        entry = next((e for e in hass.config_entries.async_loaded_entries(DOMAIN) if e.entry_id == message.get("doorbell")), None)
        if entry is None or message.get("type") not in ("button", "answered", "poll"):
            return web.json_response({"ok": False, "error": "unknown"}, status=404)
        if message["type"] == "answered":  # this phone answered: the others stop ringing
            return web.json_response({"ok": mark_answered(hass, entry, str(message.get("ring", "")) or None, phone[0])})
        if message["type"] == "poll":  # a ringing phone asking whether somebody else has answered
            return web.json_response({"ok": True, "answered": is_answered(hass, entry, str(message.get("ring", "")))})
        try:
            done = await async_run(hass, entry, int(message.get("button", -1)))
        except Exception as err:  # noqa: BLE001 - say it failed, and why in the log
            _LOGGER.warning("Quick option %s failed: %s", message.get("button"), err)
            return web.json_response({"ok": False, "error": "failed"}, status=500)
        return web.json_response({"ok": done}, status=200 if done else 404)

    webhook.async_register(hass, DOMAIN, "Reocom app", webhook_id, handle, local_only=True, allowed_methods=["POST"])
    return webhook_id
