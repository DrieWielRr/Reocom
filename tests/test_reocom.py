"""Config flow, webhook and ring, on a real Home Assistant core with the doorbell faked."""

import asyncio
import json
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from homeassistant.components import webhook
from homeassistant.core import HomeAssistant
from homeassistant.helpers import device_registry as dr, entity_registry as er
from homeassistant.data_entry_flow import FlowResultType
from pytest_homeassistant_custom_component.common import MockConfigEntry, async_capture_events, async_fire_time_changed, async_mock_service
from pytest_homeassistant_custom_component.typing import ClientSessionGenerator
from reolink_aio.exceptions import CredentialsInvalidError

from custom_components.reocom.const import DOMAIN, EVENT_RING, VISITOR_HOLD
from custom_components.reocom.crypto import SealError, open_package, package_phone_id, pairing_code, seal

FORM = {"name": "Front door", "host": "192.0.2.10", "port": 80, "username": "reocom", "password": "secret"}


def fake_host(**kwargs):
    api = MagicMock()
    api.get_host_data = AsyncMock(**kwargs)
    api.get_states = AsyncMock()
    api.logout = AsyncMock()
    api.get_snapshot = AsyncMock(return_value=b"\xff\xd8jpeg")
    api.set_volume = AsyncMock()
    api.play_quick_reply = AsyncMock()
    api.nvr_name = "Doorbell"
    api.is_admin = True
    api.model = "Video Doorbell"
    api.sw_version = "1.0"
    api.supported = lambda channel, capability: capability in ("volume", "volume_speak", "volume_doorbell", "play_quick_reply", "quick_reply")
    api.volume = lambda channel: 40
    api.volume_speak = lambda channel: 70
    api.volume_doorbell = lambda channel: 90
    api.chime_list = []
    api.chime = lambda dev_id: next((c for c in api.chime_list if c.dev_id == dev_id), None)
    api.quick_reply_dict = lambda channel: {-1: "off", 1: "On our way", 2: "Leave it at the door"}
    return api


async def _start_flow(hass: HomeAssistant):
    result = await hass.config_entries.flow.async_init(DOMAIN, context={"source": "user"})
    return await hass.config_entries.flow.async_configure(result["flow_id"], FORM)


def _webhook_id(hass: HomeAssistant) -> str:
    return next(iter(hass.data["webhook"]))


async def _advance(hass, result):
    """Let the progress task finish and move the flow on."""
    await hass.async_block_till_done()
    result = await hass.config_entries.flow.async_configure(result["flow_id"])
    if result["type"] is FlowResultType.SHOW_PROGRESS_DONE:
        result = await hass.config_entries.flow.async_configure(result["flow_id"])
    return result


async def test_setup_checks_the_test_message_then_a_real_press(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await _start_flow(hass)
        # Nothing is saved until the doorbell has been heard twice.
        assert result["type"] is FlowResultType.SHOW_PROGRESS and result["step_id"] == "webhook"
        assert "/api/webhook/" in result["description_placeholders"]["url"]
        client = await hass_client_no_auth()
        url = f"/api/webhook/{_webhook_id(hass)}"

        # Check one: the doorbell's test message.
        assert (await client.post(url, json={"alarm": {"type": "TEST"}})).status == 200
        result = await _advance(hass, result)
        assert result["type"] is FlowResultType.SHOW_PROGRESS and result["step_id"] == "visitor"
        assert hass.config_entries.async_entries(DOMAIN) == []

        # Check two: motion does not count; a real press does.
        await client.post(url, json={"alarm": {"type": "MD"}})
        await client.post(url, json={"alarm": {"type": "TEST"}})
        await asyncio.sleep(0.05)  # not block_till_done: the flow's own wait is still pending
        assert hass.config_entries.flow.async_get(result["flow_id"])["step_id"] == "visitor"
        await client.post(url, json={"alarm": {"type": "VISITOR"}})
        result = await _advance(hass, result)
        assert result["type"] is FlowResultType.FORM and result["step_id"] == "heard"
        result = await hass.config_entries.flow.async_configure(result["flow_id"], {"notify": ["mobile_app_phone"]})
        await hass.async_block_till_done()

    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert result["options"] == {"notify": ["mobile_app_phone"]}
    assert result["data"]["webhook_id"] in hass.data["webhook"]  # the entry listens on the same address


async def test_a_real_press_first_skips_the_second_check(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await _start_flow(hass)
        client = await hass_client_no_auth()
        await client.post(f"/api/webhook/{_webhook_id(hass)}", json={"alarm": {"type": "VISITOR"}})
        result = await _advance(hass, result)
    assert result["type"] is FlowResultType.FORM and result["step_id"] == "heard"


async def test_no_press_can_be_retried_or_skipped(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()), patch("custom_components.reocom.config_flow.TEST_WAIT_SECONDS", 0.3), patch("custom_components.reocom.config_flow.PRESS_WAIT_SECONDS", 0.3):
        result = await _start_flow(hass)
        client = await hass_client_no_auth()
        await client.post(f"/api/webhook/{_webhook_id(hass)}", json={"alarm": {"type": "TEST"}})
        result = await _advance(hass, result)
        assert result["step_id"] == "visitor"
        await asyncio.sleep(0.5)
        result = await _advance(hass, result)
        assert result["type"] is FlowResultType.FORM and result["step_id"] == "visitor_silent"

        result = await hass.config_entries.flow.async_configure(result["flow_id"], {"action": "retry"})
        assert result["type"] is FlowResultType.SHOW_PROGRESS and result["step_id"] == "visitor"
        await asyncio.sleep(0.5)
        result = await _advance(hass, result)
        assert result["step_id"] == "visitor_silent"

        result = await hass.config_entries.flow.async_configure(result["flow_id"], {"action": "skip"})
        assert result["type"] is FlowResultType.FORM and result["step_id"] == "heard"
        result = await hass.config_entries.flow.async_configure(result["flow_id"], {"notify": []})
        await hass.async_block_till_done()
    assert result["type"] is FlowResultType.CREATE_ENTRY


async def test_setup_ignores_other_calls_and_can_time_out(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()), patch("custom_components.reocom.config_flow.TEST_WAIT_SECONDS", 0.3):
        result = await _start_flow(hass)
        client = await hass_client_no_auth()
        await client.post(f"/api/webhook/{_webhook_id(hass)}", json={"alarm": {"type": "MD"}})
        await asyncio.sleep(0.5)
        await hass.async_block_till_done()
        result = await hass.config_entries.flow.async_configure(result["flow_id"])
        if result["type"] is FlowResultType.SHOW_PROGRESS_DONE:
            result = await hass.config_entries.flow.async_configure(result["flow_id"])
    assert result["type"] is FlowResultType.FORM and result["step_id"] == "silent"
    assert hass.config_entries.async_entries(DOMAIN) == []
    assert "webhook" not in hass.data or not hass.data["webhook"]


async def test_abandoned_setup_leaves_no_webhook(hass: HomeAssistant) -> None:
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await _start_flow(hass)
        assert hass.data["webhook"]
        hass.config_entries.flow.async_abort(result["flow_id"])
        await hass.async_block_till_done()
    assert not hass.data.get("webhook")


async def test_config_flow_wrong_password(hass: HomeAssistant) -> None:
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host(side_effect=CredentialsInvalidError("no"))):
        result = await hass.config_entries.flow.async_init(DOMAIN, context={"source": "user"})
        result = await hass.config_entries.flow.async_configure(result["flow_id"], FORM)
    assert result["errors"] == {"base": "invalid_auth"}


async def _entry(hass: HomeAssistant, notify=("mobile_app_phone",), host=None) -> MockConfigEntry:
    entry = MockConfigEntry(
        domain=DOMAIN,
        title="Front door",
        data={**FORM, "channel": 0, "webhook_id": "abc123"},
        options={"notify": list(notify)},
    )
    entry.add_to_hass(hass)
    with patch("custom_components.reocom.doorbell.Host", return_value=host or fake_host()):
        assert await hass.config_entries.async_setup(entry.entry_id)
        await hass.async_block_till_done()
    return entry


async def test_visitor_webhook_rings_phones(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    events = async_capture_events(hass, EVENT_RING)
    entry = await _entry(hass)
    phone_id, key = await hass.data[DOMAIN]["keys"].async_pair("mobile_app_phone")
    client = await hass_client_no_auth()
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        resp = await client.post("/api/webhook/abc123", json={"alarm": {"type": "VISITOR", "channel": 0}})
        assert resp.status == 200 and resp.headers["Server"] == "reocom"
        await hass.async_block_till_done()

    assert len(events) == 1 and events[0].data["kind"] == "VISITOR"
    assert len(calls) == 1
    data = calls[0].data
    assert data["title"] == "Front door"
    assert data["data"]["image"].startswith(f"/api/reocom/snapshot/{entry.entry_id}")  # needs a login, not /local
    uri = data["data"]["actions"][0]["uri"]
    assert uri.startswith("intent:#Intent;package=app.reocom;") and ";S.blob=" in uri
    assert data["data"]["clickAction"] == uri
    # The phone's own key opens the package, and nothing readable travels outside it.
    package = uri.split(";S.blob=")[1].removesuffix(";end")
    assert package_phone_id(package) == phone_id and "secret" not in uri and "192.0.2.10" not in uri
    contents = json.loads(open_package(key, package))
    assert contents["ring"] is True  # the app rings for this one
    assert contents["v"] == 1 and contents["name"] == "Front door" and contents["webhook"] == "abc123"
    assert contents["camera"] == {"host": "192.0.2.10", "port": 9000, "user": "reocom", "password": "secret"}
    assert hass.data[DOMAIN]["snapshots"][entry.entry_id] == b"\xff\xd8jpeg"  # in memory, nothing written to www
    assert not (tmp_path / "www" / "reocom").exists()
    assert "secret" not in str(data)


async def test_motion_does_not_ring(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    client = await hass_client_no_auth()
    resp = await client.post("/api/webhook/abc123", json={"alarm": {"type": "MD", "message": "a visitor test was not here", "channel": 0}})
    assert resp.status == 200
    await hass.async_block_till_done()
    assert calls == []


async def test_ring_without_snapshot_still_notifies(hass: HomeAssistant) -> None:
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    broken = fake_host()
    broken.get_snapshot = AsyncMock(side_effect=TimeoutError)
    await _entry(hass, host=broken)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    assert len(calls) == 1 and "image" not in calls[0].data["data"]


async def test_one_session_serves_every_ring(hass: HomeAssistant) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    host = fake_host()
    await _entry(hass, host=host)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    assert host.get_host_data.await_count == 1 and host.get_snapshot.await_count == 2


async def test_visitor_sensor_follows_the_button(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, freezer) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    client = await hass_client_no_auth()
    assert hass.states.get("binary_sensor.front_door_visitor").state == "off"
    await client.post("/api/webhook/abc123", json={"alarm": {"type": "VISITOR"}})
    await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.front_door_visitor").state == "on"
    freezer.tick(VISITOR_HOLD + 1)
    async_fire_time_changed(hass)
    await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.front_door_visitor").state == "off"


def _alarm(kind: str, message: str) -> dict:
    return {"alarm": {"type": kind, "message": message, "channel": 0}}


async def test_alarm_sensors_appear_when_the_alarm_does(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    client = await hass_client_no_auth()
    # Only the visitor sensor exists until the doorbell reports something else.
    assert hass.states.get("binary_sensor.front_door_visitor") is not None
    assert [s.entity_id for s in hass.states.async_all("binary_sensor")] == ["binary_sensor.front_door_visitor"]

    await client.post("/api/webhook/abc123", json=_alarm("VEHICLE", "Vehicle Detected from Front door camera"))
    await hass.async_block_till_done()
    state = hass.states.get("binary_sensor.front_door_vehicle_detected")
    assert state.state == "on" and state.attributes["alarm_type"] == "VEHICLE"
    assert state.name == "Front door Vehicle Detected"
    assert hass.states.get("binary_sensor.front_door_visitor").state == "off"
    assert calls == []  # detection never rings

    await client.post("/api/webhook/abc123", json=_alarm("MD", "Motion Detected from Front door camera"))
    await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.front_door_motion_detected").state == "on"


async def test_alarm_sensors_return_after_a_restart(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    entry = await _entry(hass)
    client = await hass_client_no_auth()
    await client.post("/api/webhook/abc123", json=_alarm("VEHICLE", "Vehicle Detected from Front door camera"))
    await hass.async_block_till_done()
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        assert await hass.config_entries.async_reload(entry.entry_id)
        await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.front_door_vehicle_detected").state == "off"
    # ...and it works without a second creation when the alarm comes again.
    await client.post("/api/webhook/abc123", json=_alarm("VEHICLE", "Vehicle Detected from Front door camera"))
    await hass.async_block_till_done()
    assert hass.states.get("binary_sensor.front_door_vehicle_detected").state == "on"
    assert len(hass.states.async_all("binary_sensor")) == 2


async def test_the_test_message_sets_no_sensor(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    client = await hass_client_no_auth()
    await client.post("/api/webhook/abc123", json=_alarm("TEST", "If you receive this message it means you have successfully set up your device"))
    await hass.async_block_till_done()
    assert [s.entity_id for s in hass.states.async_all("binary_sensor")] == ["binary_sensor.front_door_visitor"]


async def test_volumes_can_be_read_and_set(hass: HomeAssistant) -> None:
    host = fake_host()
    await _entry(hass, host=host)
    assert hass.states.get("number.front_door_doorbell_volume").state == "90"
    await hass.services.async_call("number", "set_value", {"entity_id": "number.front_door_doorbell_volume", "value": 55}, blocking=True)
    host.set_volume.assert_awaited_once_with(0, volume_doorbell=55)


async def test_reply_select_plays_the_chosen_reply(hass: HomeAssistant) -> None:
    host = fake_host()
    await _entry(hass, host=host)
    state = hass.states.get("select.front_door_reply")
    assert state.attributes["options"] == ["On our way", "Leave it at the door"]  # the doorbell's "off" is not a reply
    await hass.services.async_call("select", "select_option", {"entity_id": "select.front_door_reply", "option": "Leave it at the door"}, blocking=True)
    host.play_quick_reply.assert_awaited_once_with(0, 2)
    # No state is kept, so the same reply can be played again.
    assert hass.states.get("select.front_door_reply").state == "unknown"
    await hass.services.async_call("select", "select_option", {"entity_id": "select.front_door_reply", "option": "Leave it at the door"}, blocking=True)
    assert host.play_quick_reply.await_count == 2


async def test_options_set_phones_and_read_interval(hass: HomeAssistant) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    result = await hass.config_entries.options.async_init(entry.entry_id)
    assert result["type"] is FlowResultType.MENU and result["menu_options"] == ["settings", "app_user", "quick", "pair", "test_ring"]
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "settings"})
    # The options show the address to set in the doorbell, as it was set up.
    assert result["description_placeholders"]["url"].endswith("/api/webhook/abc123")
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"notify": ["mobile_app_phone"], "scan_interval": 120})
        await hass.async_block_till_done()
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert entry.options["scan_interval"] == 120 and entry.runtime_data.update_interval.total_seconds() == 120


async def test_unload_removes_webhook(hass: HomeAssistant) -> None:
    entry = await _entry(hass)
    assert await hass.config_entries.async_unload(entry.entry_id)
    assert "abc123" not in hass.data.get("webhook", {})


async def test_the_doorbells_own_test_message_rings(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    client = await hass_client_no_auth()
    body = {"alarm": {"alarmTime": "2026-01-01T00:00:00.000+0000", "channel": 0, "name": "A webhook test message", "title": "Test message", "type": "TEST"}}
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        resp = await client.post("/api/webhook/abc123", json=body)
        assert resp.status == 200 and await resp.json() == {"status": "ok"}
        # The doorbell rejects an empty Server header, which Home Assistant adds unless we give it a value.
        assert resp.headers["Server"] == "reocom"
        await hass.async_block_till_done()
    assert len(calls) == 1


async def test_volumes_and_replies_need_an_administrator_on_the_doorbell(hass: HomeAssistant) -> None:
    host = fake_host()
    host.is_admin = False
    await _entry(hass, host=host)
    assert not hass.states.async_all("number")
    assert hass.states.get("select.front_door_reply") is None  # a normal user is refused


async def test_setup_says_when_the_user_is_not_an_administrator(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator) -> None:
    host = fake_host()
    host.is_admin = False
    with patch("custom_components.reocom.doorbell.Host", return_value=host):
        result = await _start_flow(hass)
        client = await hass_client_no_auth()
        await client.post(f"/api/webhook/{_webhook_id(hass)}", json={"alarm": {"type": "VISITOR"}})
        result = await _advance(hass, result)
    assert result["step_id"] == "heard" and "not an administrator" in result["description_placeholders"]["admin_note"]


async def test_an_unpaired_phone_still_rings_but_cannot_answer(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    data = calls[0].data
    assert "actions" not in data["data"] and "clickAction" not in data["data"]
    assert "Pair this phone" in data["message"]


async def test_the_phones_get_the_app_user_never_the_administrator(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    entry = MockConfigEntry(
        domain=DOMAIN,
        title="Front door",
        data={**FORM, "channel": 0, "webhook_id": "abc123", "app_username": "viewer", "app_password": "viewpass"},
        options={"notify": ["mobile_app_phone"]},
    )
    entry.add_to_hass(hass)
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        assert await hass.config_entries.async_setup(entry.entry_id)
        await hass.async_block_till_done()
    phone_id, key = await hass.data[DOMAIN]["keys"].async_pair("mobile_app_phone")
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    package = calls[0].data["data"]["clickAction"].split(";S.blob=")[1].removesuffix(";end")
    camera = json.loads(open_package(key, package))["camera"]
    assert camera["user"] == "viewer" and camera["password"] == "viewpass"
    assert "secret" not in json.dumps(camera)


async def test_another_phones_key_cannot_open_the_package(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    keys = hass.data[DOMAIN]["keys"]
    await keys.async_pair("mobile_app_phone")
    _, other_key = await keys.async_pair("mobile_app_other")
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    package = calls[0].data["data"]["clickAction"].split(";S.blob=")[1].removesuffix(";end")
    with pytest.raises(SealError):
        open_package(other_key, package)


async def _pair(hass: HomeAssistant, entry, phone="mobile_app_phone"):
    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "pair"})
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"phone": phone})
    assert result["step_id"] == "pair_show"
    return result


async def test_pairing_a_phone_from_the_options(hass: HomeAssistant) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    result = await _pair(hass, entry)
    code = result["description_placeholders"]["code"]
    phone_id, key = hass.data[DOMAIN]["keys"].get("mobile_app_phone")
    assert code == pairing_code(phone_id, key) and code.startswith("reocom1:")

    # Pairing again makes a new key, so a lost or reset phone can be paired afresh.
    first = key
    await _pair(hass, entry)
    assert hass.data[DOMAIN]["keys"].get("mobile_app_phone")[1] != first


async def test_after_the_scan_the_doorbells_can_be_sent_to_the_phone(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    first = await _entry(hass)
    second = MockConfigEntry(domain=DOMAIN, title="Back door", data={**FORM, "name": "Back door", "host": "192.0.2.11", "channel": 0, "webhook_id": "def456"}, options={})
    second.add_to_hass(hass)
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        assert await hass.config_entries.async_setup(second.entry_id)
        await hass.async_block_till_done()

    result = await _pair(hass, first)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {})  # the QR screen's Submit
    assert result["type"] is FlowResultType.MENU and result["menu_options"] == ["open_app", "send_doorbells", "skip"]
    assert calls == []  # nothing goes out until the person chooses

    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "send_doorbells"})
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert len(calls) == 1
    phone_id, key = hass.data[DOMAIN]["keys"].get("mobile_app_phone")
    uri = calls[0].data["data"]["clickAction"]
    assert uri.startswith("intent:#Intent;package=app.reocom;") and ";S.blob=" in uri and ";S.blob1=" in uri
    packages = [part.split("=", 1)[1] for part in uri.removesuffix(";end").split(";") if part.startswith("S.blob")]
    assert sorted(json.loads(open_package(key, p))["name"] for p in packages) == ["Back door", "Front door"]
    assert "secret" not in uri


async def test_the_app_can_be_opened_directly_on_the_phone(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    result = await _pair(hass, entry)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {})
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "open_app"})
    assert result["type"] is FlowResultType.CREATE_ENTRY and len(calls) == 1
    # The Home Assistant app launches Reocom itself: a command, not a notification to tap.
    assert calls[0].data["message"] == "command_activity"
    data = calls[0].data["data"]
    assert data["intent_package_name"] == "app.reocom" and data["intent_class_name"] == "app.reocom.CallActivity"
    assert data["intent_action"]
    phone_id, key = hass.data[DOMAIN]["keys"].get("mobile_app_phone")
    extras = dict(extra.split(":", 2)[:2] for extra in data["intent_extras"].split(","))
    assert set(extras) == {"blob"} and data["intent_extras"].endswith(":String")  # typed, so never read as a number
    assert json.loads(open_package(key, extras["blob"]))["name"] == "Front door"
    assert "," not in extras["blob"] and ":" not in extras["blob"]  # the format's separators


async def test_skipping_sends_nothing(hass: HomeAssistant) -> None:
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    result = await _pair(hass, entry)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {})
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "skip"})
    assert result["type"] is FlowResultType.CREATE_ENTRY and calls == []


async def test_the_send_doorbells_service(hass: HomeAssistant, tmp_path) -> None:
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    await _entry(hass)
    with pytest.raises(Exception):  # nothing is paired yet
        await hass.services.async_call(DOMAIN, "send_doorbells", {}, blocking=True)
    await hass.data[DOMAIN]["keys"].async_pair("mobile_app_phone")
    await hass.services.async_call(DOMAIN, "send_doorbells", {}, blocking=True)
    assert len(calls) == 1 and "S.blob=" in calls[0].data["data"]["clickAction"]


async def test_keys_survive_a_restart(hass: HomeAssistant, hass_storage) -> None:
    from custom_components.reocom.keys import PhoneKeys

    keys = PhoneKeys(hass)
    await keys.async_load()
    phone_id, key = await keys.async_pair("mobile_app_phone")
    again = PhoneKeys(hass)
    await again.async_load()
    assert again.get("mobile_app_phone") == (phone_id, key)


async def _paired_entry(hass: HomeAssistant, tmp_path, mode=None, host=None):
    hass.config.config_dir = str(tmp_path)
    calls = async_mock_service(hass, "notify", "mobile_app_phone")
    options = {"notify": ["mobile_app_phone"]}
    if mode:
        options["ring_mode"] = mode
    entry = MockConfigEntry(domain=DOMAIN, title="Front door", data={**FORM, "channel": 0, "webhook_id": "abc123"}, options=options)
    entry.add_to_hass(hass)
    with patch("custom_components.reocom.doorbell.Host", return_value=host or fake_host()):
        assert await hass.config_entries.async_setup(entry.entry_id)
        await hass.async_block_till_done()
    phone_id, key = await hass.data[DOMAIN]["keys"].async_pair("mobile_app_phone")
    return entry, calls, key


@pytest.mark.parametrize(("mode", "messages"), [(None, ["notification"]), ("notify", ["notification"]), ("open_app", ["command"]), ("both", ["command", "notification"])])
async def test_a_ring_reaches_the_phone_by_the_chosen_mode(hass: HomeAssistant, tmp_path, mode, messages) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path, mode)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    kinds = ["command" if c.data.get("message") == "command_activity" else "notification" for c in calls]
    assert kinds == messages
    for call in calls:
        if call.data.get("message") == "command_activity":
            blob = call.data["data"]["intent_extras"].split(",")[0].split(":")[1]
        else:
            blob = call.data["data"]["clickAction"].split(";S.blob=")[1].removesuffix(";end")
        assert json.loads(open_package(key, blob))["ring"] is True  # both ways carry a ring


async def test_a_test_ring_can_be_sent_from_the_options(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path, "open_app")
    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "test_ring"})
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert len(calls) == 1 and calls[0].data["message"] == "command_activity"
    assert "reocom_" not in str(entry.options)  # nothing in the options changed


async def test_the_ring_mode_is_chosen_in_the_options(hass: HomeAssistant) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "settings"})
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"notify": ["mobile_app_phone"], "ring_mode": "both", "scan_interval": 60})
        await hass.async_block_till_done()
    assert entry.options["ring_mode"] == "both"


GATE = [{"action": "cover.open_cover", "target": {"entity_id": "cover.gate"}}]


async def _add_quick(hass: HomeAssistant, entry, label, kind, detail, icon="gate", hold=True):
    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "quick"})
    if result["step_id"] == "quick":  # there are options already: choose to add one
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"slot": "new"})
    assert result["step_id"] == "quick_edit"
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"label": label, "icon": icon, "type": kind, "hold": hold})
    assert result["step_id"] == "quick_detail"
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await hass.config_entries.options.async_configure(result["flow_id"], detail)
        await hass.async_block_till_done()
    assert result["type"] is FlowResultType.CREATE_ENTRY


async def test_quick_options_are_added_edited_and_removed(hass: HomeAssistant) -> None:
    async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass)
    await _add_quick(hass, entry, "Open gate", "action", {"action": GATE})
    await _add_quick(hass, entry, "Reply", "reply", {"reply": "1"}, icon="reply", hold=False)
    options = entry.options["quick_options"]
    assert [(o["id"], o["label"], o["type"]) for o in sorted(options, key=lambda o: o["id"])] == [(1, "Open gate", "action"), (2, "Reply", "reply")]
    assert options[0].get("action") == GATE or options[1].get("action") == GATE

    # At most three.
    await _add_quick(hass, entry, "Porch light", "action", {"action": [{"action": "light.toggle", "target": {"entity_id": "light.porch"}}]}, icon="light")
    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "quick"})
    labels = [o["label"] for o in result["data_schema"].schema["slot"].config["options"]]
    assert labels == ["Open gate", "Reply", "Porch light"]  # no "Add" while there are three

    # Remove one.
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"slot": "2"})
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"label": "Reply", "icon": "reply", "type": "reply", "hold": False, "remove": True})
        await hass.async_block_till_done()
    assert sorted(o["label"] for o in entry.options["quick_options"]) == ["Open gate", "Porch light"]


async def test_the_phone_is_told_how_to_draw_the_options_but_not_what_they_do(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await _add_quick(hass, entry, "Open gate", "action", {"action": GATE})
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    uri = calls[-1].data["data"]["clickAction"]
    package = json.loads(open_package(key, uri.split(";S.blob=")[1].removesuffix(";end")))
    assert package["buttons"] == [{"id": 1, "label": "Open gate", "icon": "gate", "hold": True, "speaker": False}]  # nothing about the action
    assert "cover" not in json.dumps(package) and package["app"] == hass.data[DOMAIN]["app_webhook"]


def _message(key, phone_id, **fields):
    body = {"t": int(__import__("time").time()), "n": __import__("secrets").token_hex(8), "type": "button", **fields}
    return seal(phone_id, key, json.dumps(body).encode())


async def test_the_app_can_press_a_quick_option(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await _add_quick(hass, entry, "Open gate", "action", {"action": GATE})
    covers = async_mock_service(hass, "cover", "open_cover")
    events = async_capture_events(hass, "reocom_button")
    phone_id = hass.data[DOMAIN]["keys"].get("mobile_app_phone")[0]
    client = await hass_client_no_auth()
    url = f"/api/webhook/{hass.data[DOMAIN]['app_webhook']}"

    message = _message(key, phone_id, doorbell=entry.entry_id, button=1)
    resp = await client.post(url, data=message)
    await hass.async_block_till_done()
    assert resp.status == 200 and await resp.json() == {"ok": True}
    assert len(covers) == 1 and covers[0].data["entity_id"] == ["cover.gate"] and events[0].data["label"] == "Open gate"

    # The same message again is a copy: it does nothing.
    resp = await client.post(url, data=message)
    assert resp.status == 400 and len(covers) == 1


async def test_what_the_app_sends_is_checked(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await _add_quick(hass, entry, "Open gate", "action", {"action": GATE})
    covers = async_mock_service(hass, "cover", "open_cover")
    phone_id = hass.data[DOMAIN]["keys"].get("mobile_app_phone")[0]
    client = await hass_client_no_auth()
    url = f"/api/webhook/{hass.data[DOMAIN]['app_webhook']}"
    now = int(__import__("time").time())

    async def post(data):
        return (await client.post(url, data=data)).status

    assert await post(seal(phone_id, bytes(32), json.dumps({"t": now, "n": "a", "type": "button", "doorbell": entry.entry_id, "button": 1}).encode())) == 400  # another key
    assert await post("not a package") == 400
    assert await post(seal("ffffffff", key, b"{}")) == 401  # a phone that is not paired
    old = seal(phone_id, key, json.dumps({"t": now - 3600, "n": "b", "type": "button", "doorbell": entry.entry_id, "button": 1}).encode())
    assert await post(old) == 400  # too old
    assert await post(_message(key, phone_id, doorbell=entry.entry_id, button=9)) == 404  # no such option
    assert await post(_message(key, phone_id, doorbell="nope", button=1)) == 404  # no such doorbell
    await hass.async_block_till_done()
    assert covers == []  # none of it did anything


async def test_a_quick_reply_plays_the_recorded_reply(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    host = fake_host()
    hass.config.config_dir = str(tmp_path)
    async_mock_service(hass, "notify", "mobile_app_phone")
    entry = await _entry(hass, host=host)
    await _add_quick(hass, entry, "On our way", "reply", {"reply": "1"}, icon="reply", hold=False)
    phone_id, key = await hass.data[DOMAIN]["keys"].async_pair("mobile_app_phone")
    client = await hass_client_no_auth()
    with patch("custom_components.reocom.doorbell.Host", return_value=host):
        resp = await client.post(f"/api/webhook/{hass.data[DOMAIN]['app_webhook']}", data=_message(key, phone_id, doorbell=entry.entry_id, button=1))
    assert resp.status == 200
    entry.runtime_data.api.play_quick_reply.assert_awaited_with(0, 1)


async def test_frigate_is_sent_to_the_app_for_the_recording_link(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)

    async def package():
        await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
        uri = calls[-1].data["data"]["clickAction"]
        return json.loads(open_package(key, uri.split(";S.blob=")[1].removesuffix(";end")))

    assert (await package())["frigate"] is None  # not set: nothing is sent

    result = await hass.config_entries.options.async_init(entry.entry_id)
    result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "settings"})
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        await hass.config_entries.options.async_configure(
            result["flow_id"], {"notify": ["mobile_app_phone"], "ring_mode": "notify", "scan_interval": 60, "frigate_url": "http://frigate.example:5000/", "frigate_camera": "front_door"}
        )
        await hass.async_block_till_done()
    assert (await package())["frigate"] == {"url": "http://frigate.example:5000", "camera": "front_door"}  # no trailing slash


def test_a_half_set_frigate_sends_nothing() -> None:
    from custom_components.reocom.quick import frigate_view

    def entry(**options):
        return MockConfigEntry(domain=DOMAIN, data={}, options=options)

    assert frigate_view(entry(frigate_url="http://frigate.example:5000")) is None  # the camera name is missing
    assert frigate_view(entry(frigate_url="not a url", frigate_camera="front")) is None
    assert frigate_view(entry(frigate_url=" http://frigate.example:5000/ ", frigate_camera=" front ")) == {"url": "http://frigate.example:5000", "camera": "front"}


async def test_one_answer_silences_the_other_phones(hass: HomeAssistant, hass_client_no_auth: ClientSessionGenerator, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    events = async_capture_events(hass, "reocom_answered")
    phone_id = hass.data[DOMAIN]["keys"].get("mobile_app_phone")[0]
    client = await hass_client_no_auth()
    url = f"/api/webhook/{hass.data[DOMAIN]['app_webhook']}"
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    uri = calls[-1].data["data"]["clickAction"]
    ring_id = json.loads(open_package(key, uri.split(";S.blob=")[1].removesuffix(";end")))["ringId"]
    assert ring_id

    async def post(kind, ring=ring_id):
        resp = await client.post(url, data=_message(key, phone_id, type=kind, doorbell=entry.entry_id, ring=ring))
        return resp.status, await resp.json()

    assert await post("poll") == (200, {"ok": True, "answered": False})
    assert await post("answered", "another ring") == (200, {"ok": False})  # not this ring
    assert await post("answered") == (200, {"ok": True})
    assert await post("poll") == (200, {"ok": True, "answered": True})
    await hass.async_block_till_done()
    assert len(events) == 1

    # A new ring starts unanswered.
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    assert await post("poll") == (200, {"ok": True, "answered": False})


async def test_an_answered_sensor_answers_the_ring(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    events = async_capture_events(hass, "reocom_answered")
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        hass.config_entries.async_update_entry(entry, options={**entry.options, "answered_sensor": "binary_sensor.door"})
        await hass.async_block_till_done()
    hass.states.async_set("binary_sensor.door", "on")  # nobody is ringing: nothing to answer
    await hass.async_block_till_done()
    assert events == []
    hass.states.async_set("binary_sensor.door", "off")
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    hass.states.async_set("binary_sensor.door", "on")
    await hass.async_block_till_done()
    assert len(events) == 1 and events[0].data["by"] == "sensor"


async def test_deleting_the_doorbell_cleans_up(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    assert entry.entry_id in hass.data[DOMAIN]["snapshots"] and entry.entry_id in hass.data[DOMAIN]["rings"]
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        await hass.config_entries.async_remove(entry.entry_id)
        await hass.async_block_till_done()
    assert entry.entry_id not in hass.data[DOMAIN]["snapshots"] and entry.entry_id not in hass.data[DOMAIN]["rings"]


async def test_a_snapshot_left_by_an_older_version_is_removed(hass: HomeAssistant, tmp_path) -> None:
    old = tmp_path / "www" / "reocom"
    old.mkdir(parents=True)
    entry = MockConfigEntry(domain=DOMAIN, title="Front door", data={**FORM, "channel": 0, "webhook_id": "abc123"}, options={"notify": []}, entry_id="old1")
    (old / "old1.jpg").write_bytes(b"old")
    hass.config.config_dir = str(tmp_path)
    entry.add_to_hass(hass)
    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        assert await hass.config_entries.async_setup(entry.entry_id)
        await hass.async_block_till_done()
    assert not old.exists()  # the file, and the folder with it


async def test_the_snapshot_needs_a_login(hass: HomeAssistant, hass_client, hass_client_no_auth, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    path = f"/api/reocom/snapshot/{entry.entry_id}"
    assert (await (await hass_client_no_auth()).get(path)).status == 401
    resp = await (await hass_client()).get(path)
    assert resp.status == 200 and resp.content_type == "image/jpeg" and await resp.read() == b"\xff\xd8jpeg"
    assert (await (await hass_client()).get("/api/reocom/snapshot/unknown")).status == 404



def fake_chime():
    chime = MagicMock()
    chime.dev_id = 7
    chime.name = "Hallway chime"
    chime.online = True
    chime.volume = 2
    chime.led_state = True
    chime.silent_time = 0
    chime.sw_version = "1.0"
    chime.chime_event_types = ["visitor", "md"]
    chime.tone_name = lambda event: {"visitor": "pianokey", "md": "off"}[event]
    for method in ("set_option", "set_tone", "set_silent_time", "play"):
        setattr(chime, method, AsyncMock())
    return chime


async def test_the_chime_can_be_controlled(hass: HomeAssistant, tmp_path) -> None:
    host = fake_host()
    chime = fake_chime()
    host.chime_list = [chime]
    entry, calls, key = await _paired_entry(hass, tmp_path, host=host)
    registry = er.async_get(hass)

    def entity(domain, suffix):
        return next(e.entity_id for e in registry.entities.values() if e.domain == domain and e.unique_id == f"{entry.entry_id}_chime_7_{suffix}")

    devices = dr.async_get(hass)
    chime_device = devices.async_get_device_by_identifier((DOMAIN, f"{entry.entry_id}_chime_7"), entry.entry_id)
    assert chime_device.name == "Hallway chime" and chime_device.via_device_id == devices.async_get_device_by_identifier((DOMAIN, entry.entry_id), entry.entry_id).id
    assert hass.states.get(entity("number", "volume")).state == "2"
    assert hass.states.get(entity("switch", "led")).state == "on"
    assert hass.states.get(entity("select", "tone_visitor")).state == "pianokey"
    assert hass.states.get(entity("select", "tone_md")).state == "off"

    await hass.services.async_call("number", "set_value", {"entity_id": entity("number", "volume"), "value": 4}, blocking=True)
    chime.set_option.assert_awaited_with(volume=4)
    await hass.services.async_call("number", "set_value", {"entity_id": entity("number", "silent"), "value": 30}, blocking=True)
    chime.set_silent_time.assert_awaited_with(1800)
    await hass.services.async_call("switch", "turn_off", {"entity_id": entity("switch", "led")}, blocking=True)
    chime.set_option.assert_awaited_with(led=False)
    await hass.services.async_call("select", "select_option", {"entity_id": entity("select", "tone_md"), "option": "loop"}, blocking=True)
    chime.set_tone.assert_awaited_with("md", 3)
    await hass.services.async_call("select", "select_option", {"entity_id": entity("select", "tone_visitor"), "option": "off"}, blocking=True)
    chime.set_tone.assert_awaited_with("visitor", -1)
    await hass.services.async_call("select", "select_option", {"entity_id": entity("select", "play"), "option": "moonlight"}, blocking=True)
    chime.play.assert_awaited_with(8)

    chime.online = False  # a chime out of reach shows as unavailable
    entry.runtime_data.async_update_listeners()
    assert hass.states.get(entity("switch", "led")).state == "unavailable"


async def test_saving_the_settings_keeps_the_quick_options_and_fixes_the_frigate_address(hass: HomeAssistant, tmp_path) -> None:
    entry, calls, key = await _paired_entry(hass, tmp_path)
    await _add_quick(hass, entry, "Open gate", "action", {"action": GATE})

    async def save(**fields):
        result = await hass.config_entries.options.async_init(entry.entry_id)
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "settings"})
        with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
            result = await hass.config_entries.options.async_configure(result["flow_id"], {"notify": ["mobile_app_phone"], "scan_interval": 60, "ring_mode": "notify", **fields})
            await hass.async_block_till_done()
        assert result["type"] is FlowResultType.CREATE_ENTRY

    await save(frigate_url="frigate.local:5000", frigate_camera="front", answered_sensor="binary_sensor.door")
    assert entry.options["frigate_url"] == "http://frigate.local:5000"  # an address typed without http://
    assert len(entry.options["quick_options"]) == 1  # not lost by saving the other settings
    await hass.services.async_call(DOMAIN, "test_ring", {}, blocking=True)
    uri = calls[-1].data["data"]["clickAction"]
    assert json.loads(open_package(key, uri.split(";S.blob=")[1].removesuffix(";end")))["frigate"] == {"url": "http://frigate.local:5000", "camera": "front"}

    await save()  # fields left empty are taken away
    assert "frigate_url" not in entry.options and "answered_sensor" not in entry.options and len(entry.options["quick_options"]) == 1


async def test_an_administrator_login_for_the_phones_is_flagged(hass: HomeAssistant, tmp_path) -> None:
    from homeassistant.helpers import issue_registry as ir

    entry, calls, key = await _paired_entry(hass, tmp_path)  # no app user, and the fake doorbell's user is an administrator
    issue = ir.async_get(hass).async_get_issue(DOMAIN, f"admin_login_{entry.entry_id}")
    assert issue is not None and issue.severity is ir.IssueSeverity.WARNING

    with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
        hass.config_entries.async_update_entry(entry, options={**entry.options, "app_username": "viewer", "app_password": "viewpass"})  # reloads the doorbell
        await hass.async_block_till_done()
    assert ir.async_get(hass).async_get_issue(DOMAIN, f"admin_login_{entry.entry_id}") is None  # a normal user is given


async def test_the_phones_login_can_be_set_after_the_setup(hass: HomeAssistant, tmp_path) -> None:
    from custom_components.reocom.doorbell import InvalidAuth
    from custom_components.reocom.ring import phone_login

    entry, calls, key = await _paired_entry(hass, tmp_path)
    assert phone_login(entry) == ("reocom", "secret", "main")

    async def submit(**fields):
        result = await hass.config_entries.options.async_init(entry.entry_id)
        assert "app_user" in result["menu_options"]
        result = await hass.config_entries.options.async_configure(result["flow_id"], {"next_step_id": "app_user"})
        assert "{current}" not in result["description_placeholders"]["current"] and "main user" in result["description_placeholders"]["current"] + "main user"
        with patch("custom_components.reocom.doorbell.Host", return_value=fake_host()):
            result = await hass.config_entries.options.async_configure(result["flow_id"], fields)
            await hass.async_block_till_done()
        return result

    with patch("custom_components.reocom.config_flow.async_check", side_effect=InvalidAuth):
        result = await submit(app_username="viewer", app_password="wrong")
    assert result["type"] is FlowResultType.FORM and result["errors"] == {"base": "invalid_app_auth"}

    with patch("custom_components.reocom.config_flow.async_check", return_value=False):
        result = await submit(app_username="viewer", app_password="viewpass")
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert phone_login(entry) == ("viewer", "viewpass", "app")
    assert entry.options["notify"] == ["mobile_app_phone"]  # the rest of the options stay

    result = await submit()  # left empty: back to the setup's user
    assert result["type"] is FlowResultType.CREATE_ENTRY and phone_login(entry) == ("reocom", "secret", "main")
