"""Unit tests for helpers in scripts/run_e2e.py (run: python -m pytest scripts/tests)."""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from run_e2e import dumpsys_reports_internet  # noqa: E402

API_37_WIFI = (
    "NetworkAgentInfo{network{100}  handle{432902426637}  ni{WIFI CONNECTED extra: } "
    "nc{[ Transports: WIFI Capabilities: NOT_METERED&INTERNET&NOT_RESTRICTED&VALIDATED ]}"
)
OLDER_WIFI = (
    "NetworkAgentInfo{ ni{[type: WIFI[], state: CONNECTED/CONNECTED, reason: (unspecified), "
    "extra: (none)]} nc{[ Transports: WIFI Capabilities: INTERNET&NOT_RESTRICTED&VALIDATED]}"
)


def test_api_37_connected_network_counts():
    assert dumpsys_reports_internet(API_37_WIFI)


def test_older_connected_network_counts():
    assert dumpsys_reports_internet(OLDER_WIFI)


def test_disconnected_network_does_not_count():
    dump = API_37_WIFI.replace("WIFI CONNECTED extra", "WIFI DISCONNECTED extra")
    assert not dumpsys_reports_internet(dump)


def test_connected_without_internet_does_not_count():
    dump = API_37_WIFI.replace("INTERNET&", "")
    assert not dumpsys_reports_internet(dump)


def test_empty_dump_does_not_count():
    assert not dumpsys_reports_internet("")
