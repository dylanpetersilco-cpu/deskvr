"""Closing the PC hand model while a picture is being looked at must wait for it (no native crash)."""
import threading
import time

import deskvr_hands as hands


class _SlowLandmarker:
    def __init__(self):
        self.busy = False
        self.closed_while_busy = False

    def detect_for_video(self, img, ts):
        self.busy = True
        time.sleep(0.3)
        self.busy = False
        return type("R", (), {"hand_landmarks": [], "handedness": []})()

    def close(self):
        if self.busy:
            self.closed_while_busy = True


def _model():
    m = hands.HandModel.__new__(hands.HandModel)
    m._lm = _SlowLandmarker()
    m._last_ts = 0
    m._lock = threading.Lock()
    m._closed = False
    return m


def _jpeg():
    import io
    from PIL import Image
    buf = io.BytesIO()
    Image.new("RGB", (32, 24)).save(buf, format="JPEG")
    return buf.getvalue()


def _fake_mediapipe(monkeypatch):
    import sys
    import types
    mp = types.ModuleType("mediapipe")
    mp.Image = lambda **kw: object()
    mp.ImageFormat = types.SimpleNamespace(SRGB=1)
    monkeypatch.setitem(sys.modules, "mediapipe", mp)


def test_close_waits_for_running_detect(monkeypatch):
    _fake_mediapipe(monkeypatch)
    m = _model()
    t = threading.Thread(target=m.detect, args=(_jpeg(),))
    t.start()
    time.sleep(0.1)
    m.close()
    t.join()
    assert not m._lm.closed_while_busy


def test_detect_after_close_finds_nothing(monkeypatch):
    _fake_mediapipe(monkeypatch)
    m = _model()
    m.close()
    assert m.detect(_jpeg()) == ([], 0.0)


def test_headset_connecting_during_the_startup_check_waits_for_it(monkeypatch):
    import threading as th
    started = th.Event()

    def slow_find(app_dir):
        started.set()
        time.sleep(0.3)
        return "/model.task"

    monkeypatch.setattr(hands, "find_model", slow_find)
    import sys
    import types
    mp = types.ModuleType("mediapipe")
    tasks = types.ModuleType("mediapipe.tasks")
    py = types.ModuleType("mediapipe.tasks.python")
    py.vision = types.ModuleType("mediapipe.tasks.python.vision")
    for name, mod in (("mediapipe", mp), ("mediapipe.tasks", tasks), ("mediapipe.tasks.python", py),
                      ("mediapipe.tasks.python.vision", py.vision)):
        monkeypatch.setitem(sys.modules, name, mod)
    svc = hands.HandService("/nowhere", log=lambda *_: None)
    th.Thread(target=svc.available, daemon=True).start()
    started.wait(2)
    assert svc.available() is True
