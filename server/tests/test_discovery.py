import asyncio
import socket

from mystrom_server.clock import FakeClock
from mystrom_server.devices.discovery import DiscoveryListener, parse_announcement

from .fakeplug import announcement_packet


def test_parse_announcement():
    ann = parse_announcement(announcement_packet("64002D0A0B0C", 106, 0x06), "192.168.1.20", 5.0)
    assert ann is not None
    assert (ann.mac, ann.host, ann.type_code) == ("64002D0A0B0C", "192.168.1.20", 106)
    assert parse_announcement(b"short", "x", 0) is None


async def test_listener_receives_and_expires():
    clock = FakeClock()
    listener = DiscoveryListener(clock, port=0, max_age_s=600)
    got = asyncio.Event()

    async def on_announce(ann):
        got.set()

    listener.on_announce = on_announce
    await listener.start()
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.sendto(announcement_packet("64002D0A0B0C", 120), ("127.0.0.1", listener.port))
        await asyncio.wait_for(got.wait(), 2)
        assert [a.mac for a in listener.recent()] == ["64002D0A0B0C"]
        clock.advance(601)
        assert listener.recent() == []
    finally:
        await listener.stop()
