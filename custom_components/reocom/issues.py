"""A warning in Home Assistant's Repairs when the phones are given an administrator login for the doorbell."""

from __future__ import annotations

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import issue_registry as ir

from .const import DOMAIN
from .ring import phone_login


def update_login_issue(hass: HomeAssistant, entry: ConfigEntry, is_admin: bool) -> None:
    """Phones get the login of the user from the setup unless an app user was given: say so when that user is an administrator."""
    issue_id = f"admin_login_{entry.entry_id}"
    if is_admin and phone_login(entry)[2] == "main":
        ir.async_create_issue(
            hass,
            DOMAIN,
            issue_id,
            is_fixable=False,
            severity=ir.IssueSeverity.WARNING,
            translation_key="admin_login",
            translation_placeholders={"name": entry.title},
        )
    else:
        ir.async_delete_issue(hass, DOMAIN, issue_id)


def remove_login_issue(hass: HomeAssistant, entry: ConfigEntry) -> None:
    ir.async_delete_issue(hass, DOMAIN, f"admin_login_{entry.entry_id}")
