from datetime import datetime
from zoneinfo import ZoneInfo

from mystrom_server.services.schedules import mask_to_weekdays, next_run, resolve_local, weekdays_to_mask

TZ = ZoneInfo("Europe/Zurich")
ALL = 0b1111111


def local(ts):
    return datetime.fromtimestamp(ts, TZ)


def ts(y, mo, d, h, mi, fold=0):
    return datetime(y, mo, d, h, mi, tzinfo=TZ, fold=fold).timestamp()


def test_weekday_mask_roundtrip():
    assert mask_to_weekdays(weekdays_to_mask([1, 3, 7])) == [1, 3, 7]


def test_next_run_same_day_and_next_day():
    assert local(next_run(ts(2026, 12, 15, 6, 0), "07:30", ALL, TZ)) == datetime(2026, 12, 15, 7, 30, tzinfo=TZ)
    assert local(next_run(ts(2026, 12, 15, 7, 30), "07:30", ALL, TZ)) == datetime(2026, 12, 16, 7, 30, tzinfo=TZ)


def test_next_run_respects_weekdays():
    # 15.12.2026 is a Tuesday; Saturday only -> 19.12.
    sat = weekdays_to_mask([6])
    assert local(next_run(ts(2026, 12, 15, 8, 0), "09:00", sat, TZ)).date().isoformat() == "2026-12-19"


def test_spring_forward_gap_runs_at_end_of_gap():
    # 29.03.2026: clocks jump from 02:00 to 03:00, so 02:30 does not exist.
    t = resolve_local(datetime(2026, 3, 29).date(), "02:30", TZ)
    assert local(t).strftime("%H:%M %z") == "03:00 +0200"


def test_fall_back_runs_once_at_first_occurrence():
    # 25.10.2026: 02:00-03:00 happens twice.
    first = next_run(ts(2026, 10, 25, 1, 0), "02:30", ALL, TZ)
    assert local(first).strftime("%H:%M %z") == "02:30 +0200"
    second = next_run(first, "02:30", ALL, TZ)
    assert local(second).date().isoformat() == "2026-10-26"


def test_daily_schedule_keeps_local_time_across_dst():
    t = ts(2026, 3, 28, 12, 0)
    runs = []
    for _ in range(3):
        t = next_run(t, "07:00", ALL, TZ)
        runs.append(local(t).strftime("%d.%m. %H:%M %z"))
    # 07:00 on 29.03. is already after the switch, so it is summer time.
    assert runs == ["29.03. 07:00 +0200", "30.03. 07:00 +0200", "31.03. 07:00 +0200"]
