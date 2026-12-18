"""Render the source-controlled final report to PDF with local fonts."""
import argparse
import html
import re
import subprocess
from pathlib import Path

from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import BaseDocTemplate, Frame, PageTemplate, Paragraph, Preformatted, Spacer, Table, TableStyle


def mark(value):
    value = html.escape(value.strip())
    value = re.sub(r"`([^`]+)`", r"<font name='Courier'>\1</font>", value)
    value = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", value)
    value = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", value)
    return value


def render(source, destination):
    source_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    fonts = Path("C:/Windows/Fonts")
    if fonts.exists():
        pdfmetrics.registerFont(TTFont("SegoeUI", str(fonts / "segoeui.ttf")))
        pdfmetrics.registerFont(TTFont("SegoeUI-Bold", str(fonts / "segoeuib.ttf")))
        pdfmetrics.registerFontFamily("SegoeUI", normal="SegoeUI", bold="SegoeUI-Bold")
        regular, bold = "SegoeUI", "SegoeUI-Bold"
    else:
        regular, bold = "Helvetica", "Helvetica-Bold"
    styles = {
        "title": ParagraphStyle("title", fontName=bold, fontSize=18, leading=23, spaceAfter=10),
        "h1": ParagraphStyle("h1", fontName=bold, fontSize=13, leading=16, spaceBefore=10, spaceAfter=5),
        "h2": ParagraphStyle("h2", fontName=bold, fontSize=10.5, leading=13, spaceBefore=7, spaceAfter=4),
        "body": ParagraphStyle("body", fontName=regular, fontSize=8.6, leading=12, spaceAfter=5),
        "bullet": ParagraphStyle("bullet", fontName=regular, fontSize=8.6, leading=12, leftIndent=12, firstLineIndent=-9,
                                 spaceAfter=3),
        "code": ParagraphStyle("code", fontName="Courier", fontSize=7.4, leading=9),
        "table": ParagraphStyle("table", fontName=regular, fontSize=7.0, leading=9.1),
    }
    story = []
    lines = source.read_text(encoding="utf8").splitlines()
    width = A4[0] - 72
    index = 0
    while index < len(lines):
        line = lines[index].strip()
        if line.startswith("```"):
            code = []
            index += 1
            while index < len(lines) and not lines[index].strip().startswith("```"):
                code.append(lines[index])
                index += 1
            story.append(Preformatted("\n".join(code), styles["code"], maxLineLength=110))
        elif not line:
            story.append(Spacer(1, 3))
        elif line.startswith("|") and index + 1 < len(lines) and lines[index + 1].strip().startswith("|"):
            group = []
            while index < len(lines) and lines[index].strip().startswith("|"):
                parts = [part.strip() for part in lines[index].strip().strip("|").split("|")]
                if not all(re.fullmatch(r":?-{3,}:?", part) for part in parts):
                    group.append(parts)
                index += 1
            count = max(map(len, group))
            rows = [[Paragraph(mark(cell), styles["table"]) for cell in row + [""] * (count - len(row))]
                    for row in group]
            table = Table(rows, colWidths=[width / count] * count, repeatRows=1, hAlign="LEFT")
            table.setStyle(TableStyle([
                ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#dce7f3")),
                ("GRID", (0, 0), (-1, -1), .25, colors.HexColor("#bec7d0")),
                ("VALIGN", (0, 0), (-1, -1), "TOP"),
                ("LEFTPADDING", (0, 0), (-1, -1), 4),
                ("RIGHTPADDING", (0, 0), (-1, -1), 4),
                ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
                ("TOPPADDING", (0, 0), (-1, -1), 4),
            ]))
            story.append(table)
            continue
        elif line.startswith("# "):
            story.append(Paragraph(mark(line[2:]), styles["title"]))
        elif line.startswith("## "):
            story.append(Paragraph(mark(line[3:]), styles["h1"]))
        elif line.startswith("### "):
            story.append(Paragraph(mark(line[4:]), styles["h2"]))
        elif re.match(r"^[-*] ", line):
            story.append(Paragraph(mark(line[2:]), styles["bullet"], bulletText="\u2022"))
        elif re.match(r"^\d+\. ", line):
            number, item = line.split(". ", 1)
            story.append(Paragraph(mark(item), styles["bullet"], bulletText=number + "."))
        else:
            story.append(Paragraph(mark(line), styles["body"]))
        index += 1
    destination.parent.mkdir(parents=True, exist_ok=True)
    doc = BaseDocTemplate(str(destination), pagesize=A4, leftMargin=36, rightMargin=36,
                          topMargin=44, bottomMargin=42, title="PayLink Final Report")
    frame = Frame(36, 42, width, A4[1] - 86, leftPadding=0, rightPadding=0, topPadding=0, bottomPadding=0)
    def footer(canvas, document):
        canvas.setFont(regular, 7)
        canvas.drawString(36, 24, f"PayLink | Student Brief Phase 2 | Source {source_sha[:12]}")
        canvas.drawRightString(A4[0] - 36, 24, str(document.page))
    doc.addPageTemplates(PageTemplate(id="report", frames=frame, onPage=footer))
    doc.build(story)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    arguments = parser.parse_args()
    render(arguments.source, arguments.destination)
