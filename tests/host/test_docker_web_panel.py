# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise the Docker viewer with synthetic panel frames, without iOS."""

import importlib.util
import io
import random
import struct
import unittest
from pathlib import Path
from unittest.mock import patch

try:
    from PIL import Image
except ModuleNotFoundError as exc:
    if exc.name != "PIL":
        raise
    raise unittest.SkipTest("Docker viewer tests require Pillow") from exc

SCRIPT = Path(__file__).resolve().parents[2] / "docker" / "web-panel.py"
spec = importlib.util.spec_from_file_location("web_panel", SCRIPT)
web_panel = importlib.util.module_from_spec(spec)
spec.loader.exec_module(web_panel)


def old_jpeg(w, h, rgba):
    img = Image.frombytes("RGBA", (w, h), rgba).convert("RGB")
    if w > 720:
        img = img.resize((720, int(h * 720 / w)), Image.Resampling.BILINEAR)
    out = io.BytesIO()
    img.save(out, format="JPEG", quality=82)
    return out.getvalue()


class FragmentedSocket:
    def __init__(self, wire):
        self.wire = io.BytesIO(wire)

    def recv(self, size):
        return self.wire.read(min(size, 13))

    def recv_into(self, buf):
        return self.wire.readinto(buf[:13])


class DockerWebPanelTest(unittest.TestCase):
    def test_encoded_bytes_match_rgba_path(self):
        rng = random.Random(512)
        for w, h in ((7, 9), (720, 19), (721, 19), (1100, 71)):
            with self.subTest(w=w, h=h):
                rgba = rng.randbytes(w * h * 4)
                got = web_panel.encode_frame(w, h, bytearray(rgba))
                self.assertEqual(got, old_jpeg(w, h, rgba))
                with Image.open(io.BytesIO(got)) as img:
                    self.assertEqual(img.size, (w, h) if w <= 720 else (720, int(h * 720 / w)))

    def test_stream_reads_partial_records_and_reuses_frame_storage(self):
        rng = random.Random(213)
        sizes = ((9, 10), (9, 10), (10, 9), (11, 7))
        pixels = [rng.randbytes(w * h * 4) for w, h in sizes]
        packets = [struct.pack("<4I", web_panel.FRAME, w, h, i + 1) + rgba
                   for i, ((w, h), rgba) in enumerate(zip(sizes, pixels))]
        power_off = struct.pack("<4I", web_panel.POWER, 0, 0, 0)
        partial_next_frame = struct.pack("<4I", web_panel.FRAME, 11, 7, 5) + b"\0"
        wire = packets[0] + power_off + b"".join(packets[1:]) + partial_next_frame
        bridge = web_panel.PanelBridge("unused", 0)
        actual = []
        encode = web_panel.encode_frame

        def observe(w, h, buf):
            jpg = encode(w, h, buf)
            actual.append((w, h, buf, jpg))
            return jpg

        with patch.object(web_panel, "encode_frame", side_effect=observe):
            with self.assertRaises(EOFError):
                bridge._receive(FragmentedSocket(wire))

        self.assertEqual([(w, h) for w, h, _, _ in actual], list(sizes))
        self.assertEqual([jpg for _, _, _, jpg in actual],
                         [old_jpeg(w, h, rgba) for (w, h), rgba in zip(sizes, pixels)])
        self.assertIs(actual[0][2], actual[1][2])
        self.assertIs(actual[1][2], actual[2][2])
        self.assertIsNot(actual[2][2], actual[3][2])
        self.assertEqual(bridge.frames, 4)
        self.assertEqual((bridge.width, bridge.height), sizes[-1])
        self.assertEqual(bridge.jpeg, actual[-1][3])
        self.assertFalse(bridge.power)

    def test_truncated_header_and_first_frame_do_not_publish(self):
        header = struct.pack("<4I", web_panel.FRAME, 2, 2, 1)
        for stream in (header[:7], header + b"\0"):
            bridge = web_panel.PanelBridge("unused", 0)
            with self.assertRaises(EOFError):
                bridge._receive(FragmentedSocket(stream))
            self.assertEqual(bridge.frames, 0)
            self.assertIsNone(bridge.jpeg)


if __name__ == "__main__":
    unittest.main()
