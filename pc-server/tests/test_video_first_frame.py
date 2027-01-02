"""A new stream must start with a keyframe of the real picture, never the encoder's black test frame
(that showed as a black flash on Dylan's headset every time a stream opened)."""
import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

av = pytest.importorskip("av")
np = pytest.importorskip("numpy")

import deskvr_video as video  # noqa: E402


def test_first_frame_is_the_real_picture_and_a_keyframe():
    enc = video.H264Encoder(640, 360, 30, order=["libx264"])
    white = np.full((360, 640, 4), 255, dtype=np.uint8)
    packets = enc.encode(white)
    assert packets and packets[0][0] & video.FLAG_KEYFRAME
    dec = av.CodecContext.create("h264", "r")
    means = [fr.to_ndarray(format="rgb24").mean() for _, d in packets for fr in dec.decode(av.Packet(d))]
    assert means and min(means) > 200
    enc.close()
