import httpx
import pytest

from mystrom_server.devices.base import DeviceAuthError, DeviceUnreachable
from mystrom_server.devices.client import MyStromHttp
from mystrom_server.devices.switch import SwitchDriver

from .fakeplug import FakePlug


@pytest.fixture
async def http():
    async with httpx.AsyncClient(trust_env=False) as c:
        yield c


def driver(http, plug, token=None):
    return SwitchDriver(MyStromHttp(http, plug.host, plug.port, token, timeout=2))


@pytest.mark.parametrize("type_code", [101, 106, 107, 120])
async def test_probe_and_read_all_switch_types(http, type_code):
    async with FakePlug(type_code=type_code, energy_counter=type_code != 101) as plug:
        d = driver(http, plug)
        info = await d.probe()
        assert info.mac == plug.mac
        assert info.type_code == type_code
        r = await d.read()
        assert r.relay is False
        assert (r.energy_since_boot_ws is not None) == (type_code != 101)


async def test_legacy_info_path_with_string_type(http):
    async with FakePlug(type_code="WS2", legacy_info=True) as plug:
        info = await driver(http, plug).probe()
        assert info.type_code == 106
        assert [r.path for r in plug.requests] == ["/api/v1/info", "/info.json"]


async def test_switching(http, plug):
    d = driver(http, plug)
    await d.set_relay(True)
    assert plug.relay is True
    assert (await d.read()).power_w == 100.0
    assert await d.toggle() is False
    assert plug.relay is False


async def test_referer_header_satisfies_cors(http, plug):
    await driver(http, plug).read()
    req = plug.requests[-1]
    assert "accept-encoding" in req.headers
    assert req.headers["referer"].startswith(f"http://{plug.host}")


async def test_token(http):
    async with FakePlug(token="secret") as plug:
        with pytest.raises(DeviceAuthError):
            await driver(http, plug).read()
        await driver(http, plug, token="secret").read()
        assert plug.requests[-1].headers["token"] == "secret"


async def test_offline_plug_is_unreachable(http, plug):
    plug.offline = True
    with pytest.raises(DeviceUnreachable):
        await driver(http, plug).read()


async def test_stopped_plug_is_unreachable(http):
    plug = FakePlug()
    await plug.start()
    await plug.stop()
    with pytest.raises(DeviceUnreachable):
        await driver(http, plug).read()
