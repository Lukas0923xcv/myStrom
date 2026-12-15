import pytest

from mystrom_server.devices.energy import EnergyState, advance

GAP = 90


def step(state, ts, power=None, counter=None, boot="A"):
    return advance(state, ts=ts, power_w=power, counter_ws=counter, boot_id=boot, max_gap_s=GAP)


def test_first_counter_reading_does_not_credit_energy_before_adding():
    s = step(EnergyState(), 0, 100, counter=3_600_000)  # plug says 1 kWh since boot
    assert s.total_wh == pytest.approx(0)
    s = step(s, 30, 100, counter=3_600_000 + 3600 * 10)
    assert s.total_wh == pytest.approx(10)


def test_reboot_detected_by_boot_id_keeps_total_continuous():
    s = step(EnergyState(), 0, counter=0, boot="A")
    s = step(s, 30, counter=36_000, boot="A")  # 10 Wh
    s = step(s, 60, counter=7_200, boot="B")  # rebooted, 2 Wh since
    assert s.total_wh == pytest.approx(12)
    s = step(s, 90, counter=14_400, boot="B")
    assert s.total_wh == pytest.approx(14)


def test_counter_going_down_without_boot_id_counts_as_reset():
    s = step(EnergyState(), 0, counter=0, boot=None)
    s = step(s, 30, counter=36_000, boot=None)
    s = step(s, 60, counter=3_600, boot=None)
    assert s.total_wh == pytest.approx(11)


def test_total_never_decreases_on_same_boot():
    s = step(EnergyState(), 0, counter=10_000)
    s = step(s, 30, counter=10_000)
    assert s.total_wh == pytest.approx(0)


def test_integration_without_counter():
    s = step(EnergyState(), 0, power=100)
    s = step(s, 36, power=100)  # 100 W * 36 s = 1 Wh
    assert s.total_wh == pytest.approx(1)
    assert not s.has_counter
    s = step(s, 72, power=0)  # trapezoid: avg 50 W * 36 s = 0.5 Wh
    assert s.total_wh == pytest.approx(1.5)


def test_integration_skips_long_gaps():
    s = step(EnergyState(), 0, power=100)
    s = step(s, 1000, power=100)
    assert s.total_wh == 0


def test_switch_from_integration_to_counter_continues_total():
    s = step(EnergyState(), 0, power=100)
    s = step(s, 36, power=100)
    s = step(s, 72, power=100, counter=999_999)
    assert s.total_wh == pytest.approx(1)
    s = step(s, 108, power=100, counter=999_999 + 3600)
    assert s.total_wh == pytest.approx(2)
