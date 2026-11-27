"""WeasyPrint-Druck. Startet keinen Browser."""
import os
import sys

from weasyprint import HTML

FORBIDDEN = ("http:", "https:", "<script", "<iframe")


class PrintError(Exception):
    pass


def render_pdf(html_path, pdf_path, fonts_dir):
    if not os.path.isdir(fonts_dir):
        raise PrintError("fonts_dir_fehlend")
    with open(html_path, "r", encoding="utf-8") as handle:
        markup = handle.read()

    lowered = markup.lower()
    for needle in FORBIDDEN:
        if needle in lowered:
            raise PrintError("externer_inhalt")

    # Ein PDF neben dem Ziel schreiben und erst dann umbenennen, damit ein
    # abgebrochener Druck keine halbe Datei hinterlässt.
    tmp = pdf_path + ".tmp"
    HTML(string=markup, base_url=os.path.dirname(os.path.abspath(html_path))).write_pdf(tmp)
    os.replace(tmp, pdf_path)
    return pdf_path


def main(argv):
    if len(argv) != 4:
        print("usage: print.py HTML PDF FONTS_DIR", file=sys.stderr)
        return 2
    try:
        render_pdf(argv[1], argv[2], argv[3])
    except PrintError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
