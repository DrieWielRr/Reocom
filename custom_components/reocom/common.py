"""Helpers shared by the setup and the running integration."""

from __future__ import annotations

import json
import re

from aiohttp import web

from .const import RING_EVENTS


def parse_alarm(body: str) -> dict | None:
    """The `alarm` object of a webhook call, or None when the body is not one."""
    try:
        alarm = json.loads(body)["alarm"]
        alarm["type"]
    except (ValueError, KeyError, TypeError):
        return None
    return alarm if isinstance(alarm, dict) else None


def alarm_type(body: str) -> str | None:
    """The doorbell's `alarm.type` (VISITOR, TEST, MD, VEHICLE, ...), upper case, or None."""
    alarm = parse_alarm(body)
    return str(alarm["type"]).upper() if alarm else None


def alarm_name(alarm: dict) -> str:
    """A sensor name from the doorbell's own message: "Vehicle Detected from Door" becomes "Vehicle Detected"."""
    message = re.sub(r"\s+from\s+.*$", "", str(alarm.get("message") or alarm.get("name") or "").strip(), flags=re.IGNORECASE)
    return message or str(alarm["type"]).replace("_", " ").title()


def ring_kind(body: str) -> str | None:
    """VISITOR or TEST when the doorbell says so, otherwise None: motion and person detection never ring."""
    kind = alarm_type(body)
    return kind if kind in RING_EVENTS else None


class DoorbellReply(web.Response):
    """A 200 the doorbell accepts.

    Home Assistant adds an empty `Server:` header to every answer, after the handler has
    returned. The Reolink doorbell treats that as a failure (its test button says "-1:
    Unknown error"), so the header is given a value just before the answer is sent.
    """

    def __init__(self) -> None:
        super().__init__(text=json.dumps({"status": "ok"}), content_type="application/json")

    async def prepare(self, request: web.BaseRequest):
        if not self.headers.get("Server"):
            self.headers["Server"] = "reocom"
        return await super().prepare(request)
