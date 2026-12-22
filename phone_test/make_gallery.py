"""Builds a small test gallery: portraits, copies, WhatsApp copies, blurry shots, bills, places, screenshots."""
import csv, glob, os, shutil, sys
import cv2, piexif
from PIL import Image, ImageDraw, ImageFont

src, out = sys.argv[1:3]
cam, wa, shots = [os.path.join(out, d) for d in ("DCIM/Camera", "Pictures/WhatsApp Images", "Pictures/Screenshots")]
for d in (cam, wa, shots): os.makedirs(d, exist_ok=True)
photos = sorted(glob.glob(src + "/img*.jpg"), key=lambda p: int("".join(c for c in os.path.basename(p)[:6] if c.isdigit())))

def exif(day, hour, gps=None):
    t = f"2026:11:{day:02d} {hour:02d}:10:00".encode()
    d = {"0th": {}, "Exif": {piexif.ExifIFD.DateTimeOriginal: t}, "GPS": {}}
    if gps:
        def dms(v):
            s = round(abs(v) * 3600 * 100); return ((s // 360000, 1), (s // 6000 % 60, 1), (s % 6000, 100))
        d["GPS"] = {1: b"N", 2: dms(gps[0]), 3: b"E", 4: dms(gps[1])}
    return piexif.dump(d)

for i, p in enumerate(photos):
    dst = f"{cam}/P_{os.path.basename(p)}"
    Image.open(p).convert("RGB").save(dst, quality=93, exif=exif(i % 25 + 1, i % 12 + 8, (20.2961, 85.8245) if i < 6 else (19.8135, 85.8312) if i < 10 else None))
# The same as a phone camera writes it (complete tables), for photos 7-10
for i, p in enumerate(photos[6:10], 6):
    im = Image.open(p).convert("RGB"); e = im.getexif(); e.clear()
    e[0x010F] = "Test"; e.get_ifd(0x8769)[0x9003] = f"2026:11:{i + 1:02d} 14:10:00"
    e.get_ifd(0x8825).update({0: b"\x02\x03\x00\x00", 1: "N", 2: (19.0, 48.0, 48.6), 3: "E", 4: (85.0, 49.0, 52.3)})
    im.save(f"{cam}/P_{os.path.basename(p)}", quality=93, exif=e)
for p in photos[:3]: shutil.copy(f"{cam}/P_{os.path.basename(p)}", f"{cam}/COPY_{os.path.basename(p)}")
for k, p in enumerate(photos[3:6]):
    i = cv2.imread(p); h, w = i.shape[:2]
    cv2.imwrite(f"{wa}/IMG-2026111{k}-WA000{k}.jpg", cv2.resize(i, (int(w * .6), int(h * .6))), [1, 55])
for p in photos[20:23]:
    i = cv2.imread(p); s = 1024 / max(i.shape); i = cv2.resize(i, None, fx=s, fy=s)
    cv2.imwrite(f"{cam}/BLUR_{os.path.basename(p)}", cv2.GaussianBlur(i, (0, 0), 5))
F = lambda s: ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", s)
b = Image.new("RGB", (1000, 1400), (245, 242, 235)); d = ImageDraw.Draw(b)
for n, l in enumerate(["TAX INVOICE", "Sample Electricals, Bhubaneswar", "Bill No 1042"] + [f"Item {k}   Qty {k}   Rate {k*35}.00   {k*k*35}.00" for k in range(1, 15)]):
    d.text((70, 80 + n * 58), l, font=F(30), fill=(30, 30, 40))
b.save(f"{cam}/bill.jpg"); b.save(f"{shots}/Screenshot_2026-11-20-10-00.png")
g = Image.new("RGB", (900, 900), (250, 190, 60)); d = ImageDraw.Draw(g)
d.text((90, 300), "Good Morning", font=F(100), fill=(120, 20, 20)); d.text((90, 480), "Have a nice day", font=F(80), fill=(120, 20, 20))
g.save(f"{wa}/IMG-20261118-WA0009.jpg")
