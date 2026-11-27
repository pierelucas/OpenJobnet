import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from print import PrintError, render_pdf  # noqa: E402

FONT = "file://%s" % os.path.join(
    os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
    "assets", "fonts", "LiberationSans-Regular.ttf",
)


def letter(tmp_path, extra=""):
    fonts_dir = tmp_path / "fonts"
    fonts_dir.mkdir(exist_ok=True)
    html = tmp_path / "letter.html"
    html.write_text(
        """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><style>
@font-face { font-family: "Brief"; src: url("%s"); }
@page { size: A4; margin: 0; }
body { font-family: "Brief"; }
</style></head><body><p>Sehr geehrte Damen und Herren,</p>%s</body></html>"""
        % (FONT, extra),
        encoding="utf-8",
    )
    return html, fonts_dir


def test_renders_pdf(tmp_path):
    html, fonts_dir = letter(tmp_path)
    pdf = tmp_path / "out.pdf"
    render_pdf(str(html), str(pdf), str(fonts_dir))
    assert pdf.read_bytes().startswith(b"%PDF")


@pytest.mark.parametrize("bad", ["<script>alert(1)</script>", '<iframe src="x"></iframe>', '<img src="http://x/y.png">'])
def test_rejects_external_content(tmp_path, bad):
    html, fonts_dir = letter(tmp_path, bad)
    with pytest.raises(PrintError):
        render_pdf(str(html), str(tmp_path / "out.pdf"), str(fonts_dir))
