import socket, subprocess, sys, tempfile, time, unittest
from pathlib import Path
HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE))
from escpos import decode, image_to_png  # noqa: E402
from capture import Responder, mdns_names  # noqa: E402
import star  # noqa: E402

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

    def test_star_status_poll_over_tcp(self):
        with tempfile.TemporaryDirectory() as d:
            p = subprocess.Popen([sys.executable, str(HERE / "capture.py"), "--out", d, "--ports", "19101",
                                  "--no-discovery", "--idle", "0.5"], stdout=subprocess.PIPE, text=True)
            try:
                for _ in range(50):
                    try:
                        s = socket.create_connection(("127.0.0.1", 19101), timeout=1); break
                    except OSError:
                        time.sleep(0.1)
                s.sendall(b"\x32" + bytes(50))
                got = b""
                while len(got) < 22:
                    c = s.recv(64)
                    if not c: break
                    got += c
                self.assertEqual(got, star.asb_frame(0) * 2)
                self.assertEqual(s.recv(64), b"", "the tool closes after a status poll, like a real printer")
                s.close()
                time.sleep(0.3)
                self.assertEqual(list(Path(d).glob("*.bin")), [], "status polls are not saved as jobs")
            finally:
                p.terminate(); p.wait()


# Real 28-byte StarIO query (as sent by POS apps and seen from the Square Terminal).
STAR_QUERY = b"STR_BCAST" + bytes(7) + b"RQ1.0.0\x00" + b"\x00\x1c" + b"\x64\x31"


class Star(unittest.TestCase):
    def test_firmware_query_reply(self):
        reps = Responder("TM-T88V").replies(b"\x1b#*\n\x00")
        self.assertEqual(reps, [("Star firmware query (ESC # *)", b"\x1b#*,TSP100IIILANVer2.2\n\x00")])

    def test_discovery_reply(self):
        self.assertTrue(star.is_query(STAR_QUERY))
        self.assertEqual(star.query_version(STAR_QUERY), "RQ1.0.0")
        r = star.discovery_reply("192.168.4.226", bytes.fromhex("020011223344"))
        self.assertEqual(len(r), 302)
        self.assertTrue(r.startswith(b"STR_BCAST"))
        self.assertEqual(r[0x10:0x17], b"RS1.0.1")
        self.assertEqual(r[0x18:0x1A], b"\x01\x2e")
        self.assertEqual(socket.inet_ntoa(r[0x58:0x5C]), "192.168.4.226")
        self.assertEqual(r[0x4E:0x54], bytes.fromhex("020011223344"))
        self.assertEqual(r[0xCC:0xCC + 24], b"TSP143IIILAN (STR_T-001)")
        self.assertEqual(r[0x10C:0x113], b"PRINTER")

    def test_fresh_mode_over_tcp(self):
        with tempfile.TemporaryDirectory() as d:
            p = subprocess.Popen([sys.executable, str(HERE / "capture.py"), "--out", d, "--ports", "19100",
                                  "--no-discovery", "--idle", "0.5", "--as-fresh"], stdout=subprocess.PIPE, text=True)
            try:
                for _ in range(50):
                    try:
                        c = socket.create_connection(("127.0.0.1", 19100), timeout=1); break
                    except OSError:
                        time.sleep(0.1)
                self.assertEqual(c.recv(64), star.asb_frame(0), "greets with one status frame")
                c.sendall(b"\x1b#*\n\x00")
                c.settimeout(0.4)
                with self.assertRaises(socket.timeout):
                    c.recv(64)  # no firmware reply, like Fresh KDS
                c.close()
            finally:
                p.terminate(); p.wait()

    def test_fresh_and_mimic_replies(self):
        mac = bytes.fromhex("020011223344")
        r = star.fresh_kds_reply("192.168.4.226", mac)
        self.assertEqual(len(r), 302)
        self.assertEqual(r[0x8C:0x91], b"Fresh"); self.assertEqual(r[0xCC:0xCF], b"KDS")
        self.assertEqual(socket.inet_ntoa(r[0x58:0x5C]), "192.168.4.226")
        m = star.mimic_reply(r, "10.0.0.9", bytes(6))
        self.assertEqual(socket.inet_ntoa(m[0x58:0x5C]), "10.0.0.9")
        self.assertEqual(m[0x8C:], r[0x8C:])

    def test_etb_counter_bits(self):
        for c in range(32):
            b7 = star.encode_etb(c)
            self.assertEqual(b7 & 0b10010001, 0)
            self.assertEqual(star.decode_etb(b7), c)
        self.assertEqual(star.asb_frame(0), bytes.fromhex("2386000000000000000000"))
        self.assertEqual(star.asb_frame(1, True), bytes.fromhex("2386020000000002000000"))

    def test_status_poll(self):
        self.assertTrue(star.is_status_poll(b"\x32" + bytes(50)))
        self.assertFalse(star.is_status_poll(b"\x1b@"))

    def test_stream_counts_etb_but_not_inside_raster(self):
        st = star.StarPrinterState()
        s = star.StarStream(st)
        job = (b"\x1b\x1ea\x01" + b"\x1b\x1eE\x00" + b"\x1b*rA" + b"b\x03\x00\x17\x17\x17"
               + b"\x1b*rB" + b"\x17")
        frames = []
        for i in range(0, len(job), 3):  # arrives in small pieces
            frames += s.feed(job[i:i + 3])
        self.assertEqual(st.etb, 1, "0x17 bytes inside the raster line are image data, not ETBs")
        self.assertEqual(frames[-1], star.asb_frame(1, True))
        self.assertEqual(len(frames), 2)  # one when ASB was enabled, one after the ETB


class FreshTicket(unittest.TestCase):
    """Real kitchen ticket sent by a Square Terminal to a Fresh KDS unit (2026-12-27)."""
    data = (HERE / "tests" / "fixtures" / "fresh_kitchen_ticket_1.bin").read_bytes()

    def test_detected_as_star_line_mode(self):
        import starline
        self.assertTrue(starline.is_star_line_mode(self.data))

    def test_styles(self):
        import starline
        lines = {l.text.strip(): l for l in starline.decode_lines(self.data)}
        self.assertTrue(lines["Ming"].bold)
        self.assertTrue(lines["No Trout Roe"].highlight)
        self.assertFalse(lines["Tomato Toast"].highlight)
        self.assertFalse(lines["- some custom"].bold)

    def test_parse(self):
        import ticket
        t = ticket.parse(self.data)
        self.assertEqual((t.customer, t.date, t.time, t.fulfilments),
                         ("Ming", "December 27, 2026", "10:48:48 PM", ["TO GO"]))
        self.assertEqual([(i.qty, i.name) for i in t.items], [
            (1, "Hummus Roasted Tomato Toast"), (1, "Egg Sando"),
            (1, "CryoMilk Cortado"), (1, "Cardamom Orange Latte")])
        self.assertEqual(t.items[1].modifiers, ["No Trout Roe"])
        self.assertEqual(t.items[2].modifiers, ["Extra Hot", "Dark Roast"])
        self.assertEqual(t.items[3].modifiers, ["Regular Ice", "0% Sweet", "Almond Milk", "Add Single shot"])
        self.assertEqual(t.items[3].notes, ["some custom notess"])
        self.assertEqual(t.footer, ["tesdt", "Square Register 0273"])
        self.assertEqual(t.unparsed, [])

    def test_mixed_for_here_and_to_go(self):
        import ticket
        t = ticket.parse((HERE / "tests" / "fixtures" / "fresh_kitchen_ticket_2_mixed.bin").read_bytes())
        self.assertEqual(t.fulfilments, ["FOR HERE", "TO GO"])
        self.assertEqual([(i.qty, i.name, i.fulfilment) for i in t.items],
                         [(2, "CryoMilk Cortado", "FOR HERE"), (1, "Matcha Latte", "TO GO")])
        self.assertEqual(t.items[0].modifiers, ["Hot"])
        self.assertEqual(t.items[1].modifiers, ["Extra Hot", "Honey (20g)", "Apple  (1/2 Dose) (11g)", "Personal cup"])
        self.assertEqual(t.unparsed, [])

    def test_modifier_wrapping(self):
        import ticket
        W = ticket._wrapped
        self.assertFalse(W("     [Oat]", "Hot", "Oat Hot", None), "would have fitted, so it's a new modifier")
        self.assertTrue(W("     Apple  (1/2", "Dose) (11g)", "Apple  (1/2 Dose) (11g)", None))
        self.assertFalse(W("     Add Single shot", "Oat Milk", "Add Single shot Oat Milk", None))
        self.assertTrue(W("     Add Single shot", "Oat Milk", "Add Single shot Oat Milk",
                          {"add single shot oat milk"}), "the catalog decides when it's known")

    def test_decode_command(self):
        out = subprocess.run([sys.executable, str(HERE / "capture.py"), "decode",
                              str(HERE / "tests" / "fixtures" / "fresh_kitchen_ticket_1.bin")],
                             capture_output=True, text=True).stdout
        self.assertIn("[**No Trout Roe**]", out)
        self.assertIn('"customer": "Ming"', out)


if __name__ == "__main__":
    unittest.main()
