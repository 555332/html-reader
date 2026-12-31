"""Generate bilingual reading samples and malformed inputs entirely offline."""

import argparse
from datetime import datetime, timezone
from hashlib import file_digest
from io import BytesIO
import json
import math
from pathlib import Path
import random
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

from docx import Document
from PIL import Image, ImageDraw
from pptx import Presentation
from pptx.util import Inches
import pymupdf as pdf
import xlsxwriter


TITLE = "静阅样例 / JingYue sample"
MARKERS = ("第一节 / First section", "第二节 / Second section")
BODY = (
    "清晨，河边有白鹭。A white egret stands at the river at dawn.",
    "傍晚，树影越过小径。At dusk, shadows cross the path.",
)
ROOT = Path(__file__).resolve().parent
FIXED_TIME = datetime(2020, 1, 1, tzinfo=timezone.utc)
ZIP_TIME = (2020, 1, 1, 0, 0, 0)
XHTML = 'xmlns="http://www.w3.org/1999/xhtml" xml:lang="zh" lang="zh"'


def write_text(path, value):
    path.write_bytes(value.encode("utf-8"))


def zip_entry(archive, name, content, compression=ZIP_DEFLATED):
    entry = ZipInfo(name, ZIP_TIME)
    entry.create_system = 3
    entry.external_attr = 0o100644 << 16
    archive.writestr(entry, content, compress_type=compression)


def normalize_office_zip(path):
    source = BytesIO(path.read_bytes())
    with ZipFile(source) as original, ZipFile(path, "w") as output:
        for name in sorted(original.namelist()):
            zip_entry(output, name, original.read(name))


def web_fixtures(output):
    section_markup = "".join(
        f'<h2 id="part{index}">{marker}</h2><p>{body}</p>'
        for index, (marker, body) in enumerate(zip(MARKERS, BODY), 1)
    )
    links = '<p><a href="#part2">前往第二节 / Go to section two</a></p>'
    head = f'<head><meta charset="utf-8"/><title>{TITLE}</title></head>'
    body = f"<body><h1>{TITLE}</h1>{links}{section_markup}</body>"
    write_text(output / "sample.html", f'<!DOCTYPE html><html lang="zh">{head}{body}</html>')
    write_text(output / "sample.xhtml", f'<?xml version="1.0" encoding="UTF-8"?><html {XHTML}>{head}{body}</html>')
    write_text(output / "sample.txt", f"{TITLE}\n\n{BODY[0]}\n  <标签> & literal text\n\n{BODY[1]}\n")
    sections = "\n\n".join(f"## {marker}\n\n{body}" for marker, body in zip(MARKERS, BODY))
    write_text(output / "sample.md", f"# {TITLE}\n\n{sections}\n\n| 地点 / Place | 数量 / Count |\n| --- | ---: |\n| 河边 / River | 3 |\n\n- [x] 完成 / Done\n")


def epub_fixture(path):
    nav_items = "".join(f'<li><a href="part{i}.xhtml">{label}</a></li>' for i, label in enumerate(MARKERS, 1))
    chapter_items = "".join(f'<item id="part{i}" href="part{i}.xhtml" media-type="application/xhtml+xml"/>' for i in (1, 2))
    with ZipFile(path, "w") as archive:
        zip_entry(archive, "mimetype", "application/epub+zip", ZIP_STORED)
        zip_entry(archive, "META-INF/container.xml", """<?xml version="1.0"?>
<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
<rootfiles><rootfile full-path="EPUB/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
        zip_entry(archive, "EPUB/content.opf", f"""<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="bookid">urn:uuid:7a947d4b-9fff-429b-aab0-1a556604118b</dc:identifier>
<dc:title>{TITLE}</dc:title><dc:language>zh</dc:language><dc:language>en</dc:language>
<meta property="dcterms:modified">2020-01-01T00:00:00Z</meta></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="css" href="style.css" media-type="text/css"/><item id="diagram" href="illustration.png" media-type="image/png"/>{chapter_items}</manifest>
<spine><itemref idref="part1"/><itemref idref="part2"/></spine></package>""")
        zip_entry(archive, "EPUB/nav.xhtml", f'<html {XHTML} xmlns:epub="http://www.idpf.org/2007/ops"><head><title>{TITLE}</title></head><body><nav epub:type="toc"><h1>目录 / Contents</h1><ol>{nav_items}</ol></nav></body></html>')
        zip_entry(archive, "EPUB/style.css", "h1 { color: #175454; } img { max-width: 100%; }")
        image = BytesIO()
        chart(0, 320, 120).save(image, "PNG")
        zip_entry(archive, "EPUB/illustration.png", image.getvalue())
        for index, (marker, body) in enumerate(zip(MARKERS, BODY), 1):
            extra = '<p><img src="illustration.png" alt="河水变化图 / River level chart"/></p><p><a href="part2.xhtml#section-2">下一节 / Next section</a></p>' if index == 1 else '<p><a href="part1.xhtml#section-1">上一节 / Previous section</a></p>'
            zip_entry(archive, f"EPUB/part{index}.xhtml", f'<html {XHTML}><head><title>{marker}</title><link rel="stylesheet" type="text/css" href="style.css"/></head><body><h1 id="section-{index}">{marker}</h1><p>{body}</p>{extra}</body></html>')


def office_fixtures(output):
    word = Document()
    word.core_properties.title = TITLE
    word.core_properties.created = word.core_properties.modified = FIXED_TIME
    word.add_heading(TITLE, 0)
    for marker, body in zip(MARKERS, BODY):
        word.add_heading(marker, 1)
        word.add_paragraph(body)
    table = word.add_table(rows=2, cols=2, style="Table Grid")
    table.cell(0, 0).text = "地点 / Place"
    table.cell(0, 1).text = "数量 / Count"
    table.cell(1, 0).text = "河边 / River"
    table.cell(1, 1).text = "3"
    word_path = output / "sample.docx"
    word.save(word_path)

    workbook_path = output / "sample.xlsx"
    with xlsxwriter.Workbook(workbook_path) as workbook:
        workbook.set_properties({"title": TITLE, "created": FIXED_TIME.replace(tzinfo=None)})
        date_format = workbook.add_format({"num_format": "yyyy-mm-dd"})
        for index, (marker, body) in enumerate(zip(MARKERS, BODY), 1):
            sheet = workbook.add_worksheet(("晨间 Dawn", "傍晚 Dusk")[index - 1])
            sheet.write_row(0, 0, [marker, "数量 / Count", "日期 / Date", "合计 / Total"])
            sheet.write_row(1, 0, [body, index])
            sheet.write_datetime(1, 2, FIXED_TIME.replace(tzinfo=None), date_format)
            sheet.write_formula(1, 3, "=B2*2", None, 2 * index)
            sheet.set_column(0, 0, 75)

    slides = Presentation()
    slides.core_properties.title = TITLE
    slides.core_properties.created = slides.core_properties.modified = FIXED_TIME
    for marker, body in zip(MARKERS, BODY):
        slide = slides.slides.add_slide(slides.slide_layouts[5])
        slide.shapes.title.text = marker
        slide.shapes.add_textbox(Inches(0.8), Inches(2.0), Inches(8.4), Inches(1)).text = body
        table = slide.shapes.add_table(2, 2, Inches(0.8), Inches(4), Inches(8.4), Inches(1)).table
        table.cell(0, 0).text = "地点 / Place"
        table.cell(0, 1).text = "数量 / Count"
        table.cell(1, 0).text = "河边 / River"
        table.cell(1, 1).text = "3"
    slides_path = output / "sample.pptx"
    slides.save(slides_path)
    for path in (word_path, workbook_path, slides_path):
        normalize_office_zip(path)


def chart(seed, width, height):
    """Make a distinct, readable illustration of three synthetic survey series."""
    generator = random.Random(seed)
    image = Image.new("RGB", (width, height))
    rows = bytearray()
    for y in range(height):
        tint = 7 * y // height
        for _ in range(width):
            shade = generator.randint(-8, 8)
            rows.extend((232 + shade - tint, 242 + shade - tint, 241 + shade - tint))
    image.frombytes(rows)
    draw = ImageDraw.Draw(image)
    for line in range(1, 10):
        x, y = width * line / 10, height * line / 10
        draw.line((x, 0, x, height), fill="#bfccce")
        draw.line((0, y, width, y), fill="#bfccce")
    for index, color in enumerate(("#15595f", "#985229", "#324b74")):
        points = []
        for point in range(81):
            x = (point / 80) * (width - 24) + 12
            baseline = (.28 + .21 * index) * height
            variation = math.sin(point / (6 + 2 * index) + seed / 7) * height * .13
            y = baseline + variation + generator.uniform(-.035, .035) * height
            points.append((x, y))
        draw.line(points, fill=color, width=max(2, width // 240))
    return image


def insert_lines(page, lines, start, font_data):
    page.insert_font(fontname="fixturefont", fontbuffer=font_data)
    for index, line in enumerate(lines):
        page.insert_text((54, start + index * 23), line, fontname="fixturefont", fontsize=12)


def save_pdf(document, path):
    document.set_metadata({"title": path.stem, "creationDate": "D:20200101000000Z"})
    document.subset_fonts()
    document.save(path, garbage=4, deflate=True, no_new_id=True, reproducible=True)


def pdf_fixtures(output, large_pages):
    font_data = pdf.Font("china-s").buffer
    with pdf.open() as document:
        for marker, body in zip(MARKERS, BODY):
            page = document.new_page()
            insert_lines(page, (TITLE, marker, body, "阅读标记 / Review marker"), 78, font_data)
        save_pdf(document, output / "sample.pdf")
        with pdf.open() as scan:
            for source_page in document:
                page = scan.new_page(width=source_page.rect.width, height=source_page.rect.height)
                pixels = source_page.get_pixmap(matrix=pdf.Matrix(2, 2), colorspace=pdf.csGRAY)
                page.insert_image(page.rect, pixmap=pixels)
            save_pdf(scan, output / "scan.pdf")

    if large_pages == 0:
        return
    with pdf.open() as document:
        for index in range(1, large_pages + 1):
            page = document.new_page()
            insert_lines(page, (
                f"河岸观测 / River survey {index:04d} of {large_pages:04d}",
                BODY[index % 2],
                f"站点 / Station {index % 23 + 1:02d}    样本 / Sample {index * 31:06d}",
                "三条曲线代表独立的合成测量。Three lines show separate synthetic readings.",
            ), 74, font_data)
            image = BytesIO()
            chart(index, 800, 550).save(image, "JPEG", quality=93, subsampling=0)
            page.insert_image(pdf.Rect(54, 163, 541, 498), stream=image.getvalue())
            insert_lines(page, (
                "横轴 / Horizontal axis: time in minutes",
                "纵轴 / Vertical axis: relative water level",
                f"读数中位数 / Median: {15 + index % 31}.{index % 10} cm",
            ), 535, font_data)
        save_pdf(document, output / "large.pdf")


def bad_fixtures(output):
    (output / "invalid-utf8.txt").write_bytes(b"invalid UTF-8: \xff\xfe\x80\x00")
    (output / "broken.pdf").write_bytes(b"%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\n")
    (output / "unsupported.bin").write_bytes(b"JingYue unsupported input")
    for extension in ("epub", "docx", "xlsx", "pptx"):
        with ZipFile(output / f"broken.{extension}", "w") as archive:
            zip_entry(archive, "unrelated.txt", "The required document payload is missing.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT / "build" / "fixtures")
    parser.add_argument("--large-pages", type=int, default=160, help="Set to 0 to skip generating the large PDF")
    args = parser.parse_args()
    if args.large_pages < 0:
        parser.error("--large-pages must be zero or greater")
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    web_fixtures(output)
    epub_fixture(output / "sample.epub")
    office_fixtures(output)
    pdf_fixtures(output, args.large_pages)
    bad_fixtures(output)
    filenames = [f"sample.{extension}" for extension in ("html", "xhtml", "txt", "md", "pdf", "epub", "docx", "xlsx", "pptx")]
    filenames += [f"broken.{extension}" for extension in ("pdf", "epub", "docx", "xlsx", "pptx")]
    filenames += ["scan.pdf", "invalid-utf8.txt", "unsupported.bin"]
    if args.large_pages:
        filenames.append("large.pdf")
    files = {}
    for name in sorted(filenames):
        path = output / name
        with path.open("rb") as stream:
            files[name] = {"bytes": path.stat().st_size, "sha256": file_digest(stream, "sha256").hexdigest()}
    write_text(output / "manifest.json", json.dumps({"large_pdf_pages": args.large_pages, "files": files}, indent=2) + "\n")
    print(f"Wrote {len(files)} fixtures to {output}")


if __name__ == "__main__":
    main()
