"""Renders a synthetic bank-history screenshot (fake names / numbers) used by the on-device OCR test."""
import sys
from PIL import Image, ImageDraw, ImageFont

W, H = 720, 1600
F = "C:/Windows/Fonts/"
reg = lambda s: ImageFont.truetype(F + "segoeui.ttf", s)
bold = lambda s: ImageFont.truetype(F + "segoeuib.ttf", s)

img = Image.new("RGB", (W, H), "white")
d = ImageDraw.Draw(img)
d.rectangle([0, 0, W, 60], fill=(90, 160, 220))
d.text((50, 18), "6:51", font=reg(26), fill="white")
d.text((30, 120), "Transactions", font=bold(32), fill=(80, 80, 80))
d.text((550, 120), "e-Statement", font=reg(24), fill=(30, 120, 220))
d.text((50, 222), "October     November     December", font=reg(28), fill=(30, 30, 30))
d.line([0, 293, W, 293], fill=(225, 225, 225), width=2)

rows = [
    ("08 Dec 2026", None),
    ("IDR Transfer", "25.000", ["Transfer BI Fast", "Ke BCA", "BUDI HARTONO 1234567890"]),
    ("Fee", "2.500", ["Biaya transfer BI Fast"]),
    ("06 Dec 2026", None),
    ("QR Payment", "15.000", ["Pembayaran QR", "ke INDOMARET CIPUTAT RAYA", "600000000001"]),
    ("e-money", "50.000", ["Top-up e-money", "6000000000000001"]),
    ("04 Dec 2026", None),
    ("Pay Bill/Top-up", "19.490", ["Pembayaran Tokopedia", "8800000000000002"]),
    ("Fee", "1.000", ["Biaya transaksi bank", "Pembayaran Tokopedia", "8800000000000002"]),
]
y = 300
for r in rows:
    if r[1] is None:
        d.rectangle([0, y, W, y + 70], fill=(247, 247, 247))
        d.text((28, y + 22), r[0], font=reg(24), fill=(150, 150, 150))
        y += 70
        continue
    title, amount, details = r
    top = y + 18
    d.ellipse([30, top + 4, 66, top + 40], outline=(30, 120, 220), width=4)
    d.text((84, top), title, font=bold(28), fill=(30, 30, 30))
    amt = "- Rp " + amount
    af = bold(28)
    sw = d.textlength("00", font=reg(16))
    aw = d.textlength(amt, font=af)
    ax = W - 28 - sw - aw
    d.text((ax, top), amt, font=af, fill=(30, 30, 30))
    d.text((ax + aw + 1, top - 2), "00", font=reg(16), fill=(30, 30, 30))
    dy = top + 46
    for line in details:
        d.text((84, dy), line, font=reg(22), fill=(80, 80, 80))
        dy += 27
    y = dy + 22
    d.line([0, y, W, y], fill=(230, 230, 230), width=2)
img.save(sys.argv[1])
print("saved", sys.argv[1], y)
