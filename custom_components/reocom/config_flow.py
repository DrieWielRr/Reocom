"""Setting up a doorbell, and choosing the phones that ring."""

from __future__ import annotations

import asyncio
from typing import Any

import voluptuous as vol
from homeassistant.components import webhook
from homeassistant.config_entries import ConfigEntry, ConfigFlow, ConfigFlowResult, OptionsFlow
from homeassistant.core import callback
from homeassistant.helpers import selector

from .common import DoorbellReply, ring_kind
from .crypto import pairing_code
from .ring import async_ring, async_send_doorbells
from .quick import normalize_url
from .ring import phone_login
from .const import (
    CONF_APP_PASSWORD,
    CONF_APP_USERNAME,
    CONF_CHANNEL,
    CONF_HOST,
    CONF_NAME,
    CONF_FRIGATE_CAMERA,
    CONF_ANSWERED,
    CONF_FRIGATE_URL,
    CONF_NOTIFY,
    CONF_QUICK,
    CONF_PASSWORD,
    CONF_PORT,
    CONF_RING_MODE,
    CONF_SCAN_INTERVAL,
    CONF_USERNAME,
    CONF_WEBHOOK_ID,
    DEFAULT_CHANNEL,
    DEFAULT_PORT,
    DEFAULT_RING_MODE,
    RING_MODES,
    DEFAULT_SCAN_INTERVAL,
    MIN_SCAN_INTERVAL,
    DOMAIN,
    MAX_QUICK,
    QUICK_ICONS,
    QUICK_TYPES,
)
from .doorbell import CannotConnect, InvalidAuth, async_check


def webhook_url(hass, webhook_id: str) -> str:
    try:
        return webhook.async_generate_url(hass, webhook_id, allow_external=False, allow_ip=True)
    except Exception:  # noqa: BLE001 - no URL configured: show the path alone
        return webhook.async_generate_path(webhook_id)


TEST_WAIT_SECONDS = 300  # for the doorbell's test message
PRESS_WAIT_SECONDS = 120  # for a real press; shorter, because the way out ("skip") only shows after it

# Shown on the last step when the doorbell's user is not an administrator.
NOT_ADMIN_NOTE = (
    "\n\n**This user is not an administrator on the doorbell.** Visits and alarms work, but the volumes "
    "and the recorded replies cannot be used from Home Assistant. Use an administrator user if you want that."
)


def phone_services(hass) -> list[str]:
    """The Companion app notify services, one per phone."""
    return sorted(name for name in hass.services.async_services_for_domain("notify") if name.startswith("mobile_app_"))


def phone_schema(hass, current: list[str]) -> vol.Schema:
    phones = phone_services(hass)
    return vol.Schema(
        {
            vol.Optional(CONF_NOTIFY, default=[name for name in current if name in phones]): selector.SelectSelector(
                selector.SelectSelectorConfig(options=phones, multiple=True, mode=selector.SelectSelectorMode.LIST)
            )
        }
    )


class ReocomConfigFlow(ConfigFlow, domain=DOMAIN):
    VERSION = 1

    def __init__(self) -> None:
        self._data: dict[str, Any] = {}
        self._heard: asyncio.Event | None = None
        self._wait: asyncio.Task | None = None
        self._admin = False  # the doorbell user is an administrator there
        self._listening = False  # the temporary webhook is registered
        self._expect: set[str] = set()
        self._kind: str | None = None  # what the doorbell sent in the last check

    async def async_step_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        if user_input is not None:
            try:
                self._admin = await async_check(self.hass, user_input[CONF_HOST], user_input[CONF_PORT], user_input[CONF_USERNAME], user_input[CONF_PASSWORD])
                if user_input.get(CONF_APP_USERNAME):
                    if not user_input.get(CONF_APP_PASSWORD):
                        raise InvalidAuth
                    await async_check(self.hass, user_input[CONF_HOST], user_input[CONF_PORT], user_input[CONF_APP_USERNAME], user_input[CONF_APP_PASSWORD])
            except InvalidAuth:
                errors["base"] = "invalid_auth"
            except CannotConnect:
                errors["base"] = "cannot_connect"
            else:
                await self.async_set_unique_id(user_input[CONF_HOST])
                self._abort_if_unique_id_configured()
                self._data = {**user_input, CONF_CHANNEL: DEFAULT_CHANNEL, CONF_WEBHOOK_ID: webhook.async_generate_id()}
                return await self.async_step_webhook()

        schema = vol.Schema(
            {
                vol.Required(CONF_NAME): str,
                vol.Required(CONF_HOST): str,
                vol.Required(CONF_PORT, default=DEFAULT_PORT): int,
                vol.Required(CONF_USERNAME): str,
                vol.Required(CONF_PASSWORD): selector.TextSelector(selector.TextSelectorConfig(type=selector.TextSelectorType.PASSWORD)),
                vol.Optional(CONF_APP_USERNAME): str,
                vol.Optional(CONF_APP_PASSWORD): selector.TextSelector(selector.TextSelectorConfig(type=selector.TextSelectorType.PASSWORD)),
            }
        )
        return self.async_show_form(step_id="user", data_schema=self.add_suggested_values_to_schema(schema, user_input), errors=errors)

    async def _wait_for_call(self, seconds: float) -> bool:
        """True when the call we are waiting for arrives, False after a while."""
        assert self._heard is not None
        try:
            async with asyncio.timeout(seconds):
                await self._heard.wait()
        except TimeoutError:
            return False
        return True

    def _stop_listening(self) -> None:
        if self._wait is not None:
            self._wait.cancel()
            self._wait = None
        if self._listening:
            webhook.async_unregister(self.hass, self._data[CONF_WEBHOOK_ID])
            self._listening = False
        self._heard = None

    def _listen_for(self, kinds: set[str]) -> None:
        """Wait for one of these alarm types; the address stays registered between the two checks."""
        self._heard = asyncio.Event()
        self._expect = kinds

        async def listen(hass, webhook_id, request):
            # The same handler serves both checks, so it looks at the current one each time.
            kind = ring_kind(await request.text())
            if kind in self._expect and self._heard is not None:
                self._kind = kind
                self._heard.set()
            return DoorbellReply()

        if not self._listening:
            webhook.async_register(self.hass, DOMAIN, self._data[CONF_NAME], self._data[CONF_WEBHOOK_ID], listen, local_only=True)
            self._listening = True
        self._wait = self.hass.async_create_task(self._wait_for_call(PRESS_WAIT_SECONDS if kinds == {"VISITOR"} else TEST_WAIT_SECONDS))

    async def async_step_webhook(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Check one: the address works. The doorbell's test message, or a real press, arrives."""
        if self._wait is None:
            self._listen_for({"TEST", "VISITOR"})
        if not self._wait.done():
            return self.async_show_progress(
                step_id="webhook",
                progress_action="waiting",
                progress_task=self._wait,
                description_placeholders={"url": webhook_url(self.hass, self._data[CONF_WEBHOOK_ID])},
            )
        got = self._wait.result()
        self._wait = None
        if not got:
            return self.async_show_progress_done(next_step_id="silent")
        # A real press already proves the second check.
        return self.async_show_progress_done(next_step_id="heard" if self._kind == "VISITOR" else "visitor")

    async def async_step_visitor(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Check two: a real press arrives, so the Visitor event is switched on for the webhook."""
        if self._wait is None:
            self._listen_for({"VISITOR"})
        if not self._wait.done():
            return self.async_show_progress(step_id="visitor", progress_action="waiting_visitor", progress_task=self._wait)
        got = self._wait.result()
        self._wait = None
        return self.async_show_progress_done(next_step_id="heard" if got else "visitor_silent")

    async def async_step_visitor_silent(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """No press arrived: try again, or go on and check it later."""
        if user_input is not None:
            if user_input["action"] == "skip":
                return await self.async_step_heard()
            return await self.async_step_visitor()
        return self.async_show_form(
            step_id="visitor_silent",
            data_schema=vol.Schema(
                {
                    vol.Required("action", default="retry"): selector.SelectSelector(
                        selector.SelectSelectorConfig(options=["retry", "skip"], translation_key="visitor_action", mode=selector.SelectSelectorMode.LIST)
                    )
                }
            ),
        )

    async def async_step_heard(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """The doorbell was heard: now choose who it rings."""
        if user_input is not None:
            self._stop_listening()  # the entry registers the same webhook itself
            return self.async_create_entry(title=self._data[CONF_NAME], data=self._data, options={CONF_NOTIFY: user_input.get(CONF_NOTIFY, [])})
        return self.async_show_form(
            step_id="heard",
            data_schema=phone_schema(self.hass, []),
            description_placeholders={"admin_note": "" if self._admin else NOT_ADMIN_NOTE},
        )

    async def async_step_silent(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Nothing arrived: try again, with the same address."""
        if user_input is not None:
            return await self.async_step_webhook()
        self._stop_listening()
        self._listening = False
        return self.async_show_form(
            step_id="silent",
            data_schema=vol.Schema({}),
            description_placeholders={"url": webhook_url(self.hass, self._data[CONF_WEBHOOK_ID])},
        )

    @callback
    def async_remove(self) -> None:
        if self._data.get(CONF_WEBHOOK_ID):
            self._stop_listening()

    @staticmethod
    @callback
    def async_get_options_flow(config_entry: ConfigEntry) -> OptionsFlow:
        return ReocomOptionsFlow()


class ReocomOptionsFlow(OptionsFlow):
    def __init__(self) -> None:
        self._pairing: str | None = None
        self._phone: str | None = None
        self._slot: int | None = None  # the quick option being edited; None for a new one
        self._draft: dict[str, Any] = {}

    async def async_step_init(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        return self.async_show_menu(step_id="init", menu_options=["settings", "app_user", "quick", "pair", "test_ring"])

    async def async_step_settings(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        if user_input is not None:
            # Keep what this form does not hold (the quick options); a field left empty in it is taken away.
            optional = (CONF_FRIGATE_URL, CONF_FRIGATE_CAMERA, CONF_ANSWERED)
            data = {k: v for k, v in self.config_entry.options.items() if k not in optional}
            data.update(user_input)
            data[CONF_SCAN_INTERVAL] = int(user_input[CONF_SCAN_INTERVAL])
            if data.get(CONF_FRIGATE_URL):
                data[CONF_FRIGATE_URL] = normalize_url(data[CONF_FRIGATE_URL])
            return self.async_create_entry(data={k: v for k, v in data.items() if v not in ("", None)})

        options = self.config_entry.options
        schema = phone_schema(self.hass, options.get(CONF_NOTIFY, [])).extend(
            {
                vol.Optional(CONF_FRIGATE_URL, description={"suggested_value": options.get(CONF_FRIGATE_URL, "")}): selector.TextSelector(selector.TextSelectorConfig(type=selector.TextSelectorType.URL)),
                vol.Optional(CONF_FRIGATE_CAMERA, description={"suggested_value": options.get(CONF_FRIGATE_CAMERA, "")}): str,
                vol.Optional(CONF_ANSWERED, description={"suggested_value": options.get(CONF_ANSWERED)}): selector.EntitySelector(
                    selector.EntitySelectorConfig(domain=["binary_sensor", "input_boolean", "switch"])
                ),
                vol.Required(CONF_RING_MODE, default=options.get(CONF_RING_MODE, DEFAULT_RING_MODE)): selector.SelectSelector(
                    selector.SelectSelectorConfig(options=list(RING_MODES), translation_key="ring_mode", mode=selector.SelectSelectorMode.LIST)
                ),
                vol.Required(CONF_SCAN_INTERVAL, default=options.get(CONF_SCAN_INTERVAL, DEFAULT_SCAN_INTERVAL)): selector.NumberSelector(
                    selector.NumberSelectorConfig(min=MIN_SCAN_INTERVAL, max=3600, step=5, unit_of_measurement="s", mode=selector.NumberSelectorMode.BOX)
                )
            }
        )
        return self.async_show_form(step_id="settings", data_schema=schema, description_placeholders={"url": webhook_url(self.hass, self.config_entry.data[CONF_WEBHOOK_ID]), "frigate_example": "http://frigate.local:5000"})

    # --- The doorbell login the phones get ---

    async def async_step_app_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Give the phones a normal (non-administrator) user of the doorbell, or change it, after the setup."""
        entry = self.config_entry
        errors: dict[str, str] = {}
        if user_input is not None:
            user = (user_input.get(CONF_APP_USERNAME) or "").strip()
            password = user_input.get(CONF_APP_PASSWORD) or ""
            options = {k: v for k, v in entry.options.items() if k not in (CONF_APP_USERNAME, CONF_APP_PASSWORD)}
            if not user:
                return self.async_create_entry(data=options)  # back to what the setup gave
            if not password:
                errors["base"] = "invalid_app_auth"
            else:
                try:
                    await async_check(self.hass, entry.data[CONF_HOST], entry.data[CONF_PORT], user, password)
                except InvalidAuth:
                    errors["base"] = "invalid_app_auth"
                except CannotConnect:
                    errors["base"] = "cannot_connect"
                else:
                    return self.async_create_entry(data={**options, CONF_APP_USERNAME: user, CONF_APP_PASSWORD: password})
        user, _password, source = phone_login(entry)
        schema = vol.Schema(
            {
                vol.Optional(CONF_APP_USERNAME, description={"suggested_value": user if source == "app" else ""}): str,
                vol.Optional(CONF_APP_PASSWORD): selector.TextSelector(selector.TextSelectorConfig(type=selector.TextSelectorType.PASSWORD)),
            }
        )
        current = f"the app user {user}" if source == "app" else f"the main user {user}, as given in the setup"
        return self.async_show_form(step_id="app_user", data_schema=schema, errors=errors, description_placeholders={"current": current})

    # --- Quick options: up to three shortcuts for the ringing and call screens ---

    def _quick(self) -> list[dict[str, Any]]:
        return [dict(o) for o in self.config_entry.options.get(CONF_QUICK, [])]

    def _save_quick(self, options: list[dict[str, Any]]) -> ConfigFlowResult:
        return self.async_create_entry(data={**self.config_entry.options, CONF_QUICK: options})

    async def async_step_quick(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Pick a quick option to change, or add one (up to three)."""
        options = self._quick()
        if user_input is not None:
            self._slot = None if user_input["slot"] == "new" else int(user_input["slot"])
            return await self.async_step_quick_edit()
        if not options:
            self._slot = None
            return await self.async_step_quick_edit()
        choices = [selector.SelectOptionDict(value=str(o["id"]), label=o["label"]) for o in options]
        if len(options) < MAX_QUICK:
            choices.append(selector.SelectOptionDict(value="new", label="Add a quick option"))
        schema = vol.Schema({vol.Required("slot", default=choices[0]["value"]): selector.SelectSelector(selector.SelectSelectorConfig(options=choices, mode=selector.SelectSelectorMode.LIST))})
        return self.async_show_form(step_id="quick", data_schema=schema)

    async def async_step_quick_edit(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """The look of a quick option, and whether it runs an action or plays a recorded reply."""
        options = self._quick()
        current = next((o for o in options if o["id"] == self._slot), {})
        if user_input is not None:
            if user_input.get("remove") and self._slot is not None:
                return self._save_quick([o for o in options if o["id"] != self._slot])
            self._draft = {"label": user_input["label"].strip(), "icon": user_input["icon"], "type": user_input["type"], "hold": user_input["hold"]}
            return await self.async_step_quick_detail()
        fields: dict[Any, Any] = {
            vol.Required("label", default=current.get("label", "")): str,
            vol.Required("icon", default=current.get("icon", QUICK_ICONS[0])): selector.SelectSelector(
                selector.SelectSelectorConfig(options=list(QUICK_ICONS), translation_key="quick_icon", mode=selector.SelectSelectorMode.DROPDOWN)
            ),
            vol.Required("type", default=current.get("type", QUICK_TYPES[0])): selector.SelectSelector(
                selector.SelectSelectorConfig(options=list(QUICK_TYPES), translation_key="quick_type", mode=selector.SelectSelectorMode.LIST)
            ),
            vol.Required("hold", default=current.get("hold", True)): bool,
        }
        if self._slot is not None:
            fields[vol.Optional("remove", default=False)] = bool
        return self.async_show_form(step_id="quick_edit", data_schema=vol.Schema(fields))

    async def async_step_quick_detail(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """What it does: any Home Assistant action, or one of the doorbell's recorded replies."""
        options = self._quick()
        current = next((o for o in options if o["id"] == self._slot), {})
        errors: dict[str, str] = {}
        replies: dict[str, str] = {}
        if self._draft["type"] == "reply":
            coordinator = getattr(self.config_entry, "runtime_data", None)
            if coordinator is not None and coordinator.api.supported(coordinator.channel, "play_quick_reply"):
                replies = {str(i): n for i, n in coordinator.api.quick_reply_dict(coordinator.channel).items() if i >= 0}
            if not replies:
                return self.async_show_form(step_id="quick_detail", data_schema=vol.Schema({}), errors={"base": "no_replies"})

        if user_input is not None:
            option = {**self._draft, "id": self._slot or next(i for i in range(1, MAX_QUICK + 1) if i not in {o["id"] for o in options})}
            if option["type"] == "reply":
                option["reply"] = int(user_input["reply"])
            else:
                option["action"] = user_input["action"]
            return self._save_quick([o for o in options if o["id"] != option["id"]] + [option])

        if self._draft["type"] == "reply":
            schema = vol.Schema({vol.Required("reply", default=str(current.get("reply", next(iter(replies)))) if str(current.get("reply", "")) in replies else next(iter(replies))): selector.SelectSelector(
                selector.SelectSelectorConfig(options=[selector.SelectOptionDict(value=i, label=n) for i, n in replies.items()], mode=selector.SelectSelectorMode.LIST)
            )})
        else:
            schema = vol.Schema({vol.Required("action", default=current.get("action", [])): selector.ActionSelector()})
        return self.async_show_form(step_id="quick_detail", data_schema=schema, errors=errors)

    async def async_step_test_ring(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Send a test ring to the chosen phones, the way a real one arrives with the current ring mode."""
        await async_ring(self.hass, self.config_entry, "TEST")
        return self.async_create_entry(data=self.config_entry.options)  # nothing in the options changed

    async def async_step_pair(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """Pair a phone: make a new key for it and show it as a QR code for the app to scan."""
        phones = phone_services(self.hass)
        if not phones:
            return self.async_abort(reason="no_phones")
        if user_input is not None:
            keys = self.hass.data[DOMAIN]["keys"]
            self._phone = user_input["phone"]
            phone_id, key = await keys.async_pair(self._phone)
            self._pairing = pairing_code(phone_id, key)
            return await self.async_step_pair_show()
        schema = vol.Schema(
            {
                vol.Required("phone", default=phones[0]): selector.SelectSelector(
                    selector.SelectSelectorConfig(options=phones, mode=selector.SelectSelectorMode.LIST)
                )
            }
        )
        paired = sorted(self.hass.data[DOMAIN]["keys"].paired())
        return self.async_show_form(step_id="pair", data_schema=schema, description_placeholders={"paired": ", ".join(paired) or "none"})

    async def async_step_pair_show(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        assert self._pairing is not None
        if user_input is not None:
            self._pairing = None
            return await self.async_step_pair_done()
        schema = vol.Schema(
            {
                vol.Optional("qr_code"): selector.QrCodeSelector(
                    selector.QrCodeSelectorConfig(data=self._pairing, scale=6, error_correction_level=selector.QrErrorCorrectionLevel.QUARTILE)
                )
            }
        )
        return self.async_show_form(step_id="pair_show", data_schema=schema, description_placeholders={"code": self._pairing})

    async def async_step_pair_done(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        """After the scan: the phone knows no doorbell yet; offer to send them."""
        return self.async_show_menu(step_id="pair_done", menu_options=["open_app", "send_doorbells", "skip"])

    async def async_step_open_app(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        if self._phone:
            await async_send_doorbells(self.hass, [self._phone], direct=True)
        return self.async_create_entry(data=self.config_entry.options)  # nothing in the options changed

    async def async_step_send_doorbells(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        if self._phone:
            await async_send_doorbells(self.hass, [self._phone])
        return self.async_create_entry(data=self.config_entry.options)

    async def async_step_skip(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        return self.async_create_entry(data=self.config_entry.options)
