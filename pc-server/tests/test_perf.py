import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import deskvr_perf as perf  # noqa: E402

_HEAD = '"\\\\PC\\GPU Engine(pid_{}_luid_0x0_phys_0_eng_0_engtype_3D)\\Utilization Percentage"'
TYPEPERF = ('"(PDH-CSV 4.0)",' + _HEAD.format(1) + "," + _HEAD.format(2) + "\n"
            '"12/11/2026 10:00:00.000","12.5","30.25"\n'
            "Exiting, please wait...\nThe command completed successfully.\n")


def test_gpu_use_is_the_sum_of_every_process_3d_engine():
    assert perf.parse_typeperf_gpu(TYPEPERF) == 42.8


def test_unreadable_gpu_counter_gives_no_number():
    assert perf.parse_typeperf_gpu("") is None
    assert perf.parse_typeperf_gpu('"(PDH-CSV 4.0)","x"\n"time"," "\n') is None


def test_gpu_use_is_capped_at_100():
    text = '"h","a","b"\n"t","80","70"\n'
    assert perf.parse_typeperf_gpu(text) == 100.0


def test_windows_gpu_counter_reads_or_reports_nothing():
    # On Windows the real typeperf counter is read; a machine without a GPU counter gives None, never a guess.
    import sys
    if sys.platform != "win32":
        return
    load = perf.PcLoad()
    load._read_gpu()
    print("GPU 3D use on this machine:", load._gpu)
    assert load._gpu is None or 0 <= load._gpu <= 100
