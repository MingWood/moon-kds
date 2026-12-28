import socket, subprocess, sys, tempfile, time, unittest
from pathlib import Path
HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE))
from escpos import decode, image_to_png  # noqa: E402
from capture import Responder, mdns_names  # noqa: E402

TICKET = (b"\x1b@\x1ba\x01\x1bE\x01#1042 Sam\x1bE\x00\n\x1ba\x00"
          b"1 Decaf Cortado\n   Oat milk\n1 Butter Croissant\n\x1dV\x00")

class Decode(unittest.TestCase):
    def test_text_ticket(self):
        r = decode(TICKET)
        self.assertTrue(r.verdict.startswith("TEXT"))
        self.assertEqual(r.text_lines, ["#1042 Sam", "1 Decaf Cortado", "   Oat milk", "1 Butter Croissant"])
        self.assertIn("GS V (cut)", r.commands)

    def test_gs_v_0_image(self):
        wb, h = 2, 3
        body = bytes([0xFF, 0x00, 0x0F, 0xF0, 0xAA, 0x55])
        r = decode(b"\x1b@\x1dv0\x00" + bytes([wb, 0, h, 0]) + body + b"\x1dV\x00")
        self.assertTrue(r.verdict.startswith("IMAGE"))
        img = r.images[0]
        self.assertEqual((img.width, img.height), (16, 3))
        self.assertEqual(img.rows[2], bytes([0xAA, 0x55]))
        self.assertTrue(image_to_png(img).startswith(b"\x89PNG"))

    def test_star_raster(self):
        data = b"\x1b*rA" + b"b\x02\x00\xff\x00" + b"b\x02\x00\x00\xff" + b"\x1b*rB"
        r = decode(data)
        self.assertEqual(len(r.images), 1)
        self.assertEqual((r.images[0].width, r.images[0].height), (16, 2))

    def test_esc_star_band(self):
        cols = 8
        data = b"\x1b*\x00" + bytes([cols, 0]) + bytes([0x80] * cols)
        r = decode(data)
        self.assertEqual(r.images[0].height, 8)
        self.assertEqual(r.images[0].rows[0], b"\xff")

class Status(unittest.TestCase):
    def test_replies(self):
        names = [n for n, _ in Responder("TM-T88V").replies(b"\x10\x04\x01\x1da\xff\x1bE\x01\x1b\x06\x01")]
        self.assertEqual(names, ["DLE EOT 1", "GS a", "Star status (ESC ACK SOH)"])

class Mdns(unittest.TestCase):
    def test_query_name(self):
        q = b"\x00\x00\x00\x00\x00\x01\x00\x00\x00\x00\x00\x00" + b"\x08_printer\x04_tcp\x05local\x00" + b"\x00\x0c\x00\x01"
        self.assertEqual(mdns_names(q), ["?_printer._tcp.local"])

class EndToEnd(unittest.TestCase):
    def test_capture_over_tcp(self):
        with tempfile.TemporaryDirectory() as d:
            p = subprocess.Popen([sys.executable, str(HERE / "capture.py"), "--out", d, "--ports", "19100",
                                  "--no-discovery", "--idle", "0.5"], stdout=subprocess.PIPE, text=True)
            try:
                for _ in range(50):
                    try:
                        s = socket.create_connection(("127.0.0.1", 19100), timeout=1); break
                    except OSError:
                        time.sleep(0.1)
                s.sendall(b"\x10\x04\x01")
                self.assertEqual(s.recv(1), b"\x16")
                s.sendall(TICKET); s.close()
                for _ in range(50):
                    txt = list(Path(d).glob("*.txt"))
                    if txt: break
                    time.sleep(0.1)
                self.assertTrue(txt)
                body = txt[0].read_text()
                self.assertIn("TEXT", body); self.assertIn("1 Decaf Cortado", body); self.assertIn("DLE EOT 1", body)
                self.assertEqual(len(list(Path(d).glob("*.bin"))), 1)
            finally:
                p.terminate(); p.wait()

if __name__ == "__main__":
    unittest.main()
