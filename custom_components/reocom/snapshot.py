"""The snapshot of the last ring, served to the phone's notification only to someone who is logged in to Home Assistant.

It is kept in memory (one picture per doorbell, replaced by the next ring) and never written to the `www` folder,
whose files anyone who can reach Home Assistant can fetch without logging in.
"""

from __future__ import annotations

from aiohttp import web
from homeassistant.core import HomeAssistant
from homeassistant.helpers.http import KEY_HASS, HomeAssistantView

from .const import DOMAIN

SNAPSHOT_PATH = "/api/reocom/snapshot"


def store_snapshot(hass: HomeAssistant, entry_id: str, jpeg: bytes) -> str:
    """Keeps the picture and returns the (relative) address the notification shows it from."""
    hass.data[DOMAIN].setdefault("snapshots", {})[entry_id] = jpeg
    return f"{SNAPSHOT_PATH}/{entry_id}"


class SnapshotView(HomeAssistantView):
    """GET /api/reocom/snapshot/<doorbell id>: the latest snapshot. The Companion app sends its login when it fetches it."""

    url = SNAPSHOT_PATH + "/{entry_id}"
    name = "api:reocom:snapshot"
    requires_auth = True

    async def get(self, request: web.Request, entry_id: str) -> web.Response:
        jpeg = request.app[KEY_HASS].data.get(DOMAIN, {}).get("snapshots", {}).get(entry_id)
        if jpeg is None:
            return web.Response(status=404)
        return web.Response(body=jpeg, content_type="image/jpeg", headers={"Cache-Control": "no-store"})
