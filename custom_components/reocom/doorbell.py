"""The doorbell itself: login for the config flow, and snapshots."""

from __future__ import annotations

import logging

from reolink_aio.api import Host

_LOGGER = logging.getLogger(__name__)


class CannotConnect(Exception):
    """The doorbell did not answer."""


class InvalidAuth(Exception):
    """The doorbell refused the user."""


async def async_check(hass, host: str, port: int, username: str, password: str) -> bool:
    """Log in; returns whether the user is an administrator on the doorbell."""
    from homeassistant.helpers.aiohttp_client import async_get_clientsession
    from reolink_aio.exceptions import CredentialsInvalidError, ReolinkError

    api = Host(host, username, password, port=port, aiohttp_get_session_callback=lambda: async_get_clientsession(hass, verify_ssl=False))
    try:
        await api.get_host_data()
    except CredentialsInvalidError as err:
        raise InvalidAuth from err
    except (ReolinkError, OSError, TimeoutError) as err:
        raise CannotConnect from err
    finally:
        try:
            await api.logout()
        except Exception:  # noqa: BLE001 - the doorbell is gone or logged out already
            pass
    return bool(api.is_admin)


def create_host(hass, host: str, port: int, username: str, password: str) -> Host:
    from homeassistant.helpers.aiohttp_client import async_get_clientsession

    return Host(host, username, password, port=port, aiohttp_get_session_callback=lambda: async_get_clientsession(hass, verify_ssl=False))
