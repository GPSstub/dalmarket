#!/usr/bin/env python3
"""
DalMarket 5.0 (달빛상회) Pixel-Art Resource Pack Generator & Visual UI Previewer
Target: Minecraft 26.3 (Resource Pack Format 97 / [97, 0]..[97, 1])

Generates:
  1. 8 custom pixel-art container GUI overlay textures (Moonlight Dark & Antique Gold theme)
  2. 28 crisp 16x16 pixel-art item icons (26.3 item_model components)
  3. 8 crisp pixel-art chat/role/HUD badges
  4. Font JSONs (negative space + GUI overlay glyphs + badges)
  5. Ready-to-use DalMarket-ResourcePack-26.3.zip + SHA-1 checksum
  6. 3x pixel-perfect mockups of actual in-game screens for visual inspection
"""

import hashlib
import json
import os
import zipfile
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RP_DIR = ROOT / "resourcepack" / "src"
OUT_ZIP = ROOT / "resourcepack" / "DalMarket-ResourcePack-26.3.zip"
PREVIEW_DIR = ROOT / "resourcepack" / "previews"

# ---------------------------------------------------------------------------
# Color Palette: Moonlight Dark & Antique Gold RPG Theme
# ---------------------------------------------------------------------------
C = {
    "trans": (0, 0, 0, 0),
    "outline": (10, 12, 20, 255),          # Deep obsidian border
    "gold_hi": (242, 208, 120, 255),       # Bright antique gold highlight
    "gold": (196, 146, 62, 255),           # Primary gold frame
    "gold_mid": (146, 102, 38, 255),       # Mid gold bevel
    "gold_dark": (84, 56, 22, 255),        # Shadow gold bevel
    "wood": (76, 52, 34, 255),
    "wood_dark": (48, 32, 20, 255),
    "bg_main": (21, 26, 44, 255),          # Midnight indigo base
    "bg_alt": (25, 31, 52, 255),           # Subtle dither/starlight base
    "bg_header": (30, 27, 56, 255),        # Deep twilight header
    "bg_footer": (16, 20, 35, 255),        # Darker footer bar
    "bg_card": (28, 35, 59, 255),          # Elevated panel section
    "bg_card_hi": (40, 49, 80, 255),       # Card top highlight
    "bg_card_lo": (14, 18, 32, 255),       # Card shadow
    "slot_bg": (15, 19, 33, 255),          # Recessed slot interior
    "slot_top": (9, 11, 21, 255),          # Recessed top/left shadow
    "slot_bot": (44, 54, 86, 255),         # Recessed bottom/right highlight
    "slot_gold_bg": (28, 26, 42, 255),     # Featured/active slot interior
    "slot_gold_hi": (214, 168, 78, 255),   # Highlighted slot border
    "cyan": (94, 234, 212, 255),
    "cyan_dark": (28, 122, 118, 255),
    "emerald": (74, 222, 128, 255),
    "emerald_dark": (26, 112, 58, 255),
    "emerald_bg": (19, 48, 36, 255),
    "ruby": (248, 113, 113, 255),
    "ruby_dark": (138, 36, 42, 255),
    "ruby_bg": (52, 20, 28, 255),
    "amethyst": (192, 132, 252, 255),
    "amethyst_dark": (102, 52, 158, 255),
    "sapphire": (96, 165, 250, 255),
    "sapphire_dark": (37, 84, 168, 255),
    "white": (245, 247, 255, 255),
    "silver": (182, 192, 216, 255),
    "slate": (110, 122, 152, 255),
    "star": (78, 94, 140, 255),
    "star_bright": (132, 154, 214, 255),
    "lantern": (255, 224, 122, 255),
    "lantern_glow": (235, 162, 54, 255),
}


def ensure_dir(path: Path):
    path.mkdir(parents=True, exist_ok=True)


def px(img: Image.Image, x: int, y: int, color):
    if 0 <= x < img.width and 0 <= y < img.height:
        img.putpixel((x, y), color)


def rect(draw: ImageDraw.ImageDraw, x0, y0, x1, y1, fill=None, outline=None):
    draw.rectangle([x0, y0, x1, y1], fill=fill, outline=outline)


def draw_bevel_panel(img: Image.Image, x0, y0, x1, y1, fill, hi, lo):
    d = ImageDraw.Draw(img)
    rect(d, x0, y0, x1, y1, fill=fill)
    d.line([(x0, y0), (x1, y0)], fill=hi)
    d.line([(x0, y0), (x0, y1)], fill=hi)
    d.line([(x0, y1), (x1, y1)], fill=lo)
    d.line([(x1, y0), (x1, y1)], fill=lo)


def draw_slot(img: Image.Image, x: int, y: int, accent=None):
    """Draw an 18x18 recessed Minecraft-style pixel slot at (x, y) with crisp balanced bevels."""
    d = ImageDraw.Draw(img)
    bg = C["slot_gold_bg"] if accent == "gold" else (
        C["emerald_bg"] if accent == "emerald" else (
            C["ruby_bg"] if accent == "ruby" else C["slot_bg"]
        )
    )
    rect(d, x, y, x + 17, y + 17, fill=bg)
    if accent == "gold":
        # Balanced antique gold frame around recessed slot
        rect(d, x, y, x + 17, y + 17, outline=C["gold_mid"])
        d.line([(x + 1, y), (x + 16, y)], fill=C["gold_hi"])
        d.line([(x, y + 1), (x, y + 16)], fill=C["gold"])
        d.line([(x + 1, y + 17), (x + 16, y + 17)], fill=C["gold_dark"])
        d.line([(x + 17, y + 1), (x + 17, y + 16)], fill=C["gold_dark"])
    elif accent == "emerald":
        rect(d, x, y, x + 17, y + 17, outline=C["emerald_dark"])
        d.line([(x + 1, y), (x + 16, y)], fill=C["emerald"])
        d.line([(x, y + 1), (x, y + 16)], fill=C["emerald"])
    elif accent == "ruby":
        rect(d, x, y, x + 17, y + 17, outline=C["ruby_dark"])
        d.line([(x + 1, y), (x + 16, y)], fill=C["ruby"])
        d.line([(x, y + 1), (x, y + 16)], fill=C["ruby"])
    else:
        d.line([(x, y), (x + 16, y)], fill=C["slot_top"])
        d.line([(x, y), (x, y + 16)], fill=C["slot_top"])
        d.line([(x + 1, y + 17), (x + 17, y + 17)], fill=C["slot_bot"])
        d.line([(x + 17, y + 1), (x + 17, y + 17)], fill=C["slot_bot"])
        px(img, x + 17, y, C["bg_card"])
        px(img, x, y + 17, C["bg_card"])


def draw_corner_ornament(img: Image.Image, cx: int, cy: int, flip_x=False, flip_y=False):
    """Draw a tiny antique gold corner filigree pixel ornament."""
    pts = [
        (0, 0, "gold_hi"), (1, 0, "gold_hi"), (2, 0, "gold"), (3, 0, "gold_mid"),
        (0, 1, "gold_hi"), (1, 1, "gold"), (2, 1, "gold_dark"),
        (0, 2, "gold"), (1, 2, "gold_dark"),
        (0, 3, "gold_mid"),
    ]
    for dx, dy, ck in pts:
        x = cx - dx if flip_x else cx + dx
        y = cy - dy if flip_y else cy + dy
        px(img, x, y, C[ck])


def draw_mini_moon(img: Image.Image, ox: int, oy: int):
    """Draw a tiny 7x7 crescent moon emblem in header."""
    pattern = [
        "..GGG..",
        ".GYY...",
        "GY.....",
        "GY.....",
        "GY.....",
        ".GYY...",
        "..GGG..",
    ]
    cmap = {"G": C["gold"], "Y": C["gold_hi"]}
    for dy, row in enumerate(pattern):
        for dx, ch in enumerate(row):
            if ch in cmap:
                px(img, ox + dx, oy + dy, cmap[ch])


def draw_mini_lantern(img: Image.Image, ox: int, oy: int):
    """Draw a tiny 5x7 hanging pixel lantern."""
    pattern = [
        "..D..",
        ".GGG.",
        ".GLG.",
        ".GYG.",
        ".GLG.",
        ".GGG.",
        "..D..",
    ]
    cmap = {"D": C["gold_dark"], "G": C["gold"], "L": C["lantern_glow"], "Y": C["lantern"]}
    for dy, row in enumerate(pattern):
        for dx, ch in enumerate(row):
            if ch in cmap:
                px(img, ox + dx, oy + dy, cmap[ch])


def create_base_container(rows: int = 6, accent_header_color=None) -> Image.Image:
    """
    Create a base pixel-art container GUI matching vanilla ChestMenu geometry:
      6-row chest: 176 x 222
      3-row chest: 176 x 168
    """
    w = 176
    h = 222 if rows == 6 else 168
    img = Image.new("RGBA", (w, h), C["trans"])
    d = ImageDraw.Draw(img)

    # 1. Outer obsidian outline with clipped 1px rounded corners
    rect(d, 2, 0, w - 3, h - 1, fill=C["outline"])
    rect(d, 0, 2, w - 1, h - 3, fill=C["outline"])
    rect(d, 1, 1, w - 2, h - 2, fill=C["outline"])

    # 2. Antique gold frame (2px bevel)
    rect(d, 2, 1, w - 3, h - 2, fill=C["gold_mid"])
    rect(d, 1, 2, w - 2, h - 3, fill=C["gold_mid"])
    # Top/left highlight
    d.line([(2, 1), (w - 3, 1)], fill=C["gold_hi"])
    d.line([(1, 2), (1, h - 3)], fill=C["gold_hi"])
    # Bottom/right shadow
    d.line([(2, h - 2), (w - 3, h - 2)], fill=C["gold_dark"])
    d.line([(w - 2, 2), (w - 2, h - 3)], fill=C["gold_dark"])

    # Inner obsidian inset line
    rect(d, 3, 3, w - 4, h - 4, fill=C["outline"])

    # 3. Main midnight background
    rect(d, 4, 4, w - 5, h - 5, fill=C["bg_main"])

    # Subtle checkerboard pixel texture + starlight specks
    for y in range(18, h - 5):
        for x in range(4, w - 4):
            if (x + y) % 4 == 0 and (x * 7 + y * 13) % 11 == 0:
                px(img, x, y, C["bg_alt"])

    stars = [(12, 24), (160, 28), (22, 118), (154, 116), (88, 128), (18, 132), (158, 132)]
    for sx, sy in stars:
        if sy < h - 6:
            px(img, sx, sy, C["star"])

    # 4. Header bar (y = 4..15)
    hdr_col = accent_header_color or C["bg_header"]
    rect(d, 4, 4, w - 5, 15, fill=hdr_col)
    d.line([(4, 16), (w - 5, 16)], fill=C["gold_dark"])
    d.line([(4, 15), (w - 5, 15)], fill=C["gold_mid"])

    # Corner ornaments
    draw_corner_ornament(img, 3, 3, False, False)
    draw_corner_ornament(img, w - 4, 3, True, False)
    draw_corner_ornament(img, 3, h - 4, False, True)
    draw_corner_ornament(img, w - 4, h - 4, True, True)

    # Header lanterns & crescent moon
    draw_mini_moon(img, w - 16, 6)
    draw_mini_lantern(img, w - 24, 6)

    # 5. Player inventory section (bottom)
    inv_top = 139 if rows == 6 else 85
    # Divider band between container and player inventory
    div_y = inv_top - 13
    rect(d, 4, div_y, w - 5, inv_top - 2, fill=(36, 43, 68, 255))
    d.line([(4, div_y), (w - 5, div_y)], fill=C["gold_dark"])
    d.line([(4, div_y + 1), (w - 5, div_y + 1)], fill=C["gold_mid"])
    # Subtle player inventory slots (3x9 + 1x9 hotbar)
    draw_bevel_panel(img, 6, inv_top - 1, 169, h - 6, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for r in range(3):
        for c in range(9):
            draw_slot(img, 7 + c * 18, inv_top + r * 18)
    hotbar_y = inv_top + 58
    for c in range(9):
        draw_slot(img, 7 + c * 18, hotbar_y)

    return img


def build_gui_hub() -> Image.Image:
    """\uE100 - 달빛상회 통합 메뉴 (6-row)"""
    img = create_base_container(6)
    d = ImageDraw.Draw(img)
    # Row 0 (y=17): Top profile & status strip (slots 0..8)
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c == 4 else None)

    # Economy Card (cols 1-3, row 2 -> x=25..78)
    draw_bevel_panel(img, 22, 41, 81, 76, C["bg_card"], C["gold_mid"], C["bg_card_lo"])
    rect(d, 23, 42, 80, 49, fill=(44, 36, 26, 255))
    d.line([(23, 50), (80, 50)], fill=C["gold_dark"])
    # Tiny decorative gold diamond in header strip
    for dx in [-6, -2, 2, 6]:
        px(img, 51 + dx, 45, C["gold_hi"])
        px(img, 51 + dx, 46, C["gold"])
    for c in [1, 2, 3]:
        draw_slot(img, 7 + c * 18, 53, accent="gold")

    # Community & Travel Card (cols 5-7, row 2 -> x=97..150)
    draw_bevel_panel(img, 94, 41, 153, 76, C["bg_card"], C["cyan_dark"], C["bg_card_lo"])
    rect(d, 95, 42, 152, 49, fill=(22, 42, 54, 255))
    d.line([(95, 50), (152, 50)], fill=C["cyan_dark"])
    for dx in [-6, -2, 2, 6]:
        px(img, 123 + dx, 45, C["cyan"])
        px(img, 123 + dx, 46, C["cyan_dark"])
    for c in [5, 6, 7]:
        draw_slot(img, 7 + c * 18, 53)

    # Row 4 (y=89): Utility row (cols 1, 2, 4, 6, 7 -> Home, Friends, Back, Chat, Settings)
    draw_bevel_panel(img, 22, 85, 153, 108, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [1, 2, 4, 6, 7]:
        draw_slot(img, 7 + c * 18, 89, accent="gold" if c == 2 else None)

    # Row 5 (y=107): Footer action bar
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 107, accent="ruby" if c == 8 else None)
    return img


def build_gui_shop() -> Image.Image:
    """\uE101 - 서버 변동시세 상점 (6-row)"""
    img = create_base_container(6)
    # Row 0: Category tabs (slots 1..5 + wallet 0 + info 8)
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_header"], C["gold_mid"], C["bg_card_lo"])
    draw_slot(img, 7 + 0 * 18, 17, accent="gold")
    for c in range(2, 7):
        draw_slot(img, 7 + c * 18, 17, accent="gold")
    draw_slot(img, 7 + 8 * 18, 17)

    # Rows 1..4: 4x7 clean item display shelves (cols 1..7, rows 1..4) with breathing margins!
    draw_bevel_panel(img, 23, 36, 151, 107, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for r in range(1, 5):
        for c in range(1, 8):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 5: Footer navigation bar
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 3, 4, 5, 8]:
        draw_slot(img, 7 + c * 18, 107, accent="gold" if c == 4 else None)
    return img


def build_gui_market() -> Image.Image:
    """\uE102 - 경매장 & 유저상점 (6-row)"""
    img = create_base_container(6, accent_header_color=(36, 26, 54, 255))
    # Row 0: Mode tabs (Auction / User Shop / My Listings / Mail)
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_header"], C["amethyst_dark"], C["bg_card_lo"])
    for c in [0, 2, 3, 5, 6, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c in (2, 3) else None)

    # Rows 1..4: 4x7 listings grid
    draw_bevel_panel(img, 23, 36, 151, 107, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for r in range(1, 5):
        for c in range(1, 8):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 5: Footer (Back, Prev, Register, Next, Sort)
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 2, 4, 6, 8]:
        draw_slot(img, 7 + c * 18, 107, accent="emerald" if c == 4 else None)
    return img


def build_gui_guild() -> Image.Image:
    """\uE103 - 길드 관리 (6-row)"""
    img = create_base_container(6, accent_header_color=(42, 30, 26, 255))
    # Row 0: Guild emblem, vault, level, knight summon
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_card"], C["gold_mid"], C["bg_card_lo"])
    for c in [0, 2, 4, 6, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c in (4, 6) else None)

    # Rows 1..3: 21-member roster (3x7 grid in rows 1..3, cols 1..7)
    draw_bevel_panel(img, 24, 34, 151, 89, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for r in range(1, 4):
        for c in range(1, 8):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 4: Guild action bar (Deposit, Withdraw, Summon Knight, Chat)
    draw_bevel_panel(img, 24, 89, 151, 107, C["bg_footer"], C["gold_dark"], C["bg_card_lo"])
    for c in [1, 3, 5, 7]:
        draw_slot(img, 7 + c * 18, 89, accent="gold" if c == 5 else None)

    # Row 5: Footer
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 107)
    return img


def build_gui_team() -> Image.Image:
    """\uE104 - 팀 관리 (6-row, max 8 members)"""
    img = create_base_container(6, accent_header_color=(20, 40, 52, 255))
    # Row 0: Team header
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_card"], C["cyan_dark"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c == 4 else None)

    # Rows 1..3: 8 member slots cleanly spaced (2 rows of 4: cols 1,3,5,7 on rows 1 & 3)
    draw_bevel_panel(img, 19, 36, 156, 94, C["bg_card"], C["cyan_dark"], C["bg_card_lo"])
    for r in [1, 3]:
        for c in [1, 3, 5, 7]:
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 5: Footer
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 2, 4, 6, 8]:
        draw_slot(img, 7 + c * 18, 107)
    return img


def build_gui_teleport() -> Image.Image:
    """\uE105 - 홈 & TPA 이동 (6-row)"""
    img = create_base_container(6, accent_header_color=(26, 24, 56, 255))
    # Row 0: Title bar
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_card"], C["amethyst_dark"], C["bg_card_lo"])
    for c in [0, 2, 6, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c in (2, 6) else None)

    # Left panel: Homes (rows 1..4, cols 0..3)
    draw_bevel_panel(img, 6, 36, 79, 107, C["bg_card"], C["gold_mid"], C["bg_card_lo"])
    for r in range(1, 5):
        for c in range(0, 4):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Right panel: TPA & Back (rows 1..4, cols 5..8)
    draw_bevel_panel(img, 95, 36, 169, 107, C["bg_card"], C["cyan_dark"], C["bg_card_lo"])
    for r in range(1, 5):
        for c in range(5, 9):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 5: Footer
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 107)
    return img


def build_gui_confirm() -> Image.Image:
    """\uE106 - 길드기사 소환 / TPA 수락 팝업 (3-row compact, symmetric cards)"""
    img = create_base_container(3, accent_header_color=(40, 24, 52, 255))
    d = ImageDraw.Draw(img)
    # Slot centers: col 2 -> x=52, col 4 -> x=88, col 6 -> x=124 (row 1 -> y=35..52, center y=44)
    # Left Emerald Accept Card (centered on x=52: 34..70)
    draw_bevel_panel(img, 34, 24, 70, 64, C["emerald_bg"], C["emerald"], C["emerald_dark"])
    rect(d, 36, 26, 68, 29, fill=C["emerald_dark"])
    d.line([(42, 27), (62, 27)], fill=C["emerald"])
    draw_slot(img, 7 + 2 * 18, 35, accent="emerald")

    # Center Info Card (centered on x=88: 73..103)
    draw_bevel_panel(img, 73, 22, 103, 66, C["bg_card"], C["gold_hi"], C["gold_dark"])
    d.line([(79, 25), (97, 25)], fill=C["gold_hi"])
    draw_slot(img, 7 + 4 * 18, 35, accent="gold")

    # Right Ruby Decline Card (centered on x=124: 106..142)
    draw_bevel_panel(img, 106, 24, 142, 64, C["ruby_bg"], C["ruby"], C["ruby_dark"])
    rect(d, 108, 26, 140, 29, fill=C["ruby_dark"])
    d.line([(114, 27), (134, 27)], fill=C["ruby"])
    draw_slot(img, 7 + 6 * 18, 35, accent="ruby")
    return img


def build_gui_settings() -> Image.Image:
    """\uE107 - 채팅 채널 & 개인 설정 (6-row)"""
    img = create_base_container(6, accent_header_color=(24, 34, 48, 255))
    # Row 1: Chat Channel Card (cols 2, 4, 6)
    draw_bevel_panel(img, 23, 30, 151, 56, C["bg_card"], C["cyan_dark"], C["bg_card_lo"])
    for c in [2, 4, 6]:
        draw_slot(img, 7 + c * 18, 35, accent="gold")

    # Row 3: Personal Toggle Card (HP Bar, Resource Pack Theme, Trade Notify)
    draw_bevel_panel(img, 23, 66, 151, 92, C["bg_card"], C["gold_mid"], C["bg_card_lo"])
    for c in [2, 4, 6]:
        draw_slot(img, 7 + c * 18, 71)

    # Row 5: Footer
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 4, 8]:
        draw_slot(img, 7 + c * 18, 107)
    return img


def build_gui_friends() -> Image.Image:
    """\uE108 - 친구 관리 (6-row)"""
    img = create_base_container(6, accent_header_color=(46, 24, 42, 255))
    # Row 0: Tabs (Friends / Incoming Requests / Add Online Player)
    draw_bevel_panel(img, 6, 17, 169, 35, C["bg_header"], C["ruby_dark"], C["bg_card_lo"])
    for c in [0, 2, 4, 6, 8]:
        draw_slot(img, 7 + c * 18, 17, accent="gold" if c in (2, 4, 6) else None)

    # Rows 1..4: 4x7 Friends / Requests grid
    draw_bevel_panel(img, 23, 36, 151, 107, C["bg_card"], C["bg_card_hi"], C["bg_card_lo"])
    for r in range(1, 5):
        for c in range(1, 8):
            draw_slot(img, 7 + c * 18, 17 + r * 18)

    # Row 5: Footer
    draw_bevel_panel(img, 6, 107, 169, 125, C["bg_footer"], C["bg_card_hi"], C["bg_card_lo"])
    for c in [0, 3, 4, 5, 8]:
        draw_slot(img, 7 + c * 18, 107)
    return img


# ---------------------------------------------------------------------------
# 16x16 Crisp Pixel-Art Icon Drawer (ASCII art matrix -> RGBA PNG)
# ---------------------------------------------------------------------------
ICON_PALETTE = {
    ".": (0, 0, 0, 0),
    "K": (14, 16, 24, 255),      # Dark outline
    "W": (245, 248, 255, 255),   # White highlight
    "S": (188, 198, 222, 255),   # Silver
    "D": (102, 112, 140, 255),   # Dark steel/slate
    "Y": (254, 232, 124, 255),   # Bright gold
    "G": (214, 158, 52, 255),    # Gold
    "O": (142, 92, 28, 255),     # Dark gold / bronze
    "B": (124, 82, 46, 255),     # Wood brown
    "b": (78, 50, 28, 255),      # Dark wood
    "R": (248, 92, 96, 255),     # Ruby bright
    "r": (164, 36, 44, 255),     # Ruby dark
    "E": (74, 222, 128, 255),    # Emerald bright
    "e": (28, 134, 68, 255),     # Emerald dark
    "C": (94, 234, 212, 255),    # Cyan bright
    "c": (28, 138, 134, 255),    # Cyan dark
    "P": (196, 132, 252, 255),   # Amethyst bright
    "p": (112, 54, 168, 255),    # Amethyst dark
    "U": (96, 165, 250, 255),    # Sapphire bright
    "u": (38, 86, 174, 255),     # Sapphire dark
    "N": (24, 30, 52, 255),      # Navy fill
}


def render_icon(grid: list[str]) -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for y, row in enumerate(grid[:16]):
        for x, ch in enumerate(row[:16]):
            if ch in ICON_PALETTE:
                img.putpixel((x, y), ICON_PALETTE[ch])
    return img


ICONS: dict[str, list[str]] = {
    "invisible": ["." * 16 for _ in range(16)],
    "icon_shop": [
        "....KKKKKKKK....",
        "..KKRRWWWRRKK...",
        ".KRRWWWRRWWWRK..",
        ".KrrSSrrrSSrrK..",
        ".KKKKKKKKKKKKK..",
        "..KB..YYYY..BK..",
        "..KB.YGGGGY.BK..",
        "..KB.YGWGGY.BK..",
        "..KB..GGGG..BK..",
        ".KKBBBBBBBBBBKK.",
        ".KBbbbbbbbbbbBK.",
        ".KBBBBBBBBBBBBK.",
        "..KbbKKKKKKbbK..",
        "..KbbK....KbbK..",
        "..KKKK....KKKK..",
        "................",
    ],
    "icon_auction": [
        "......KKKKK.....",
        ".....KYYYYYK....",
        "....KYGGGGGYK...",
        "...KYGGGGGGGYK..",
        "...KOGGGGGGOOK..",
        "....KKKOOOKKK...",
        "......KBBK......",
        ".....KBBbK......",
        "....KBBbK.......",
        "...KBBbK........",
        "..KBBbK.........",
        ".KBBbK..KKKKKK..",
        ".KbbK..KYYYYYYK.",
        "..KK..KGGGGGGGGK",
        "......KKKKKKKKKK",
        "................",
    ],
    "icon_usershop": [
        ".......KK.......",
        ".....KKCCKK.....",
        "...KKCCWWCCKK...",
        "..KCCWWCCWWCCK..",
        ".KccSSccccSSccK.",
        ".KKKKKKKKKKKKKK.",
        "..KBB......BBK..",
        "..KBB.KKKK.BBK..",
        "..KBB.KYYK.BBK..",
        "..KBB.KGGK.BBK..",
        ".KKBBBBBBBBBBKK.",
        ".KBBbbbbbbbbBBK.",
        ".KBBBBBBBBBBBBK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
    ],
    "icon_guild": [
        "....KKKKKKKK....",
        "..KKYYYYYYYYKK..",
        ".KYGGGGGGGGGGYK.",
        ".KYGUUUUUUUUGYK.",
        ".KYGUUYYYYUUGYK.",
        ".KYGUUYWWYUUGYK.",
        ".KYGUUYGGYUUGYK.",
        ".KYGUUYYYYUUGYK.",
        "..KYGUUUUUUGYK..",
        "..KYGuuuuuuGYK..",
        "...KYGuuuuGYK...",
        "....KYGuuGYK....",
        ".....KYGGYK.....",
        "......KYYK......",
        ".......KK.......",
        "................",
    ],
    "icon_team": [
        "..KK............",
        ".KYYK...........",
        ".KGGKKKKKKKK....",
        "..KBKCCCCCCKK...",
        "..KBKCWWWWCCCK..",
        "..KBKCCWWCCCCK..",
        "..KBKccccccccK..",
        "..KBKKKKKKKKK...",
        "..KBK...........",
        "..KBK...........",
        "..KBK...........",
        "..KBK...........",
        "..KBK...........",
        ".KBBBK..........",
        ".KKKKK..........",
        "................",
    ],
    "icon_home": [
        ".......KK.......",
        "......KRRK......",
        ".....KRRRRK.....",
        "....KRRrrRRK....",
        "...KRRrrrrRRK...",
        "..KRRrrrrrrRRK..",
        ".KRRRRRRRRRRRRK.",
        "..KBBBBBBBBBBK..",
        "..KBYYB..BYYBK..",
        "..KBYYB..BYYBK..",
        "..KBBBBKKBBBBK..",
        "..KBBBKbbKBBBK..",
        "..KBBBKbYKBBBK..",
        "..KBBBKbbKBBBK..",
        "..KKKKKKKKKKKK..",
        "................",
    ],
    "icon_tpa": [
        "....KKKKKKKK....",
        "..KKPPPPPPPPKK..",
        ".KPpNNNNNNNNpPK.",
        ".KPNNCCCCCCNNPK.",
        "KPNNCWWWWWWCNNKP",
        "KPNNCWCCCCWCNNKP",
        "KPNNCCWCCWCCNNKP",
        "KPNNCWWWWWWCNNKP",
        "KPNNCCCCCCCCNNKP",
        ".KPNNccccccNNPK.",
        ".KPpNNNNNNNNpPK.",
        "..KKPPPPPPPPKK..",
        "....KKKKKKKK....",
        "................",
        "................",
        "................",
    ],
    "icon_back": [
        ".....KKKKKK.....",
        "...KKYYYYYYKK...",
        "..KYGNNNNNNGYK..",
        ".KYGNNPPPPNNGYK.",
        ".KYGNPPWWPPNGYK.",
        ".KYGNPPNNPPNGYK.",
        ".KYGNPPNNPPNGYK.",
        ".KYGNNPPPPNNGYK.",
        ".KYGNNpNNpNNGYK.",
        "..KYGNNNNNNGYK..",
        "...KKYYYYYYKK...",
        ".....KKKKKK.....",
        "................",
        "................",
        "................",
        "................",
    ],
    "icon_settings": [
        "......KKKK......",
        "......KSSK......",
        "..KK.KSDDSK.KK..",
        ".KSSKKSDDSKKSSK.",
        ".KSDDSDDDDDDSDK.",
        "..KSDDKKKKDDSK..",
        "KKKSDKNNNNKDSKKK",
        "KSSDDKNYYNKDDSSK",
        "KSSDDKNYYNKDDSSK",
        "KKKSDKNNNNKDSKKK",
        "..KSDDKKKKDDSK..",
        ".KSDDSDDDDDDSDK.",
        ".KSSKKSDDSKKSSK.",
        "..KK.KSDDSK.KK..",
        "......KSSK......",
        "......KKKK......",
    ],
    "icon_wallet": [
        ".....KKKKKK.....",
        "....KYYYYYYK....",
        ".....KGGGGK.....",
        "....KKOOOOOK....",
        "...KBBBBBBBBK...",
        "..KBBYYYYYYBBK..",
        "..KBBYGGGGYBBK..",
        ".KBBBYGWWGYBBBK.",
        ".KBBBYGGGGYBBBK.",
        ".KBBBBYYYYBBBBK.",
        ".KBBBBbbbbBBBBK.",
        "..KBBBBbbbbBBK..",
        "...KBBBBBBBBK...",
        "....KKKKKKKK....",
        "................",
        "................",
    ],
    "icon_mail": [
        "................",
        "................",
        ".KKKKKKKKKKKKKK.",
        "KYYYYYYYYYYYYYYK",
        "KYKWWWWWWWWWWKYK",
        "KYWKWWWWWWWWKWYK",
        "KYWWKWWWWWWKWWYK",
        "KYWWWKRRRRKWWWYK",
        "KYWWWWKRRKWWWWYK",
        "KYWWWWKKKKWWWWYK",
        "KYWWWWWWWWWWWWYK",
        "KGGGGGGGGGGGGGGK",
        ".KKKKKKKKKKKKKK.",
        "................",
        "................",
        "................",
    ],
    "icon_summon": [
        "...........KKKK.",
        "..........KCCWK.",
        ".........KCCWCK.",
        "........KCCWCK..",
        ".......KCCWCK...",
        "......KCCWCK....",
        "..KK.KCCWCK.....",
        ".KYYKCCWCK......",
        "..KGYGWCK.......",
        "...KGYGK........",
        "..KBBKGYK.......",
        ".KBBbK.KK.......",
        ".KYYK...........",
        "..KK............",
        "................",
        "................",
    ],
    "icon_accept": [
        "................",
        "................",
        "............KK..",
        "...........KEEK.",
        "..........KEWWK.",
        ".........KEWWK..",
        "..KK....KEWWK...",
        ".KEEK..KEWWK....",
        ".KEWWKKEWWK.....",
        "..KEWWWWWKeK....",
        "...KEWWWKeK.....",
        "....KEWKeK......",
        ".....KEeK.......",
        "......KK........",
        "................",
        "................",
    ],
    "icon_decline": [
        "................",
        "................",
        "..KK........KK..",
        ".KRRK......KRRK.",
        ".KRWWK....KWWRK.",
        "..KRWWK..KWWRK..",
        "...KRWWKKWWRK...",
        "....KRWWWWrK....",
        "....KRWWWWrK....",
        "...KRWWKKWWrK...",
        "..KRWWK..KWWrrK.",
        ".KRWWK....KWWrK.",
        ".KrrK......KrrK.",
        "..KK........KK..",
        "................",
        "................",
    ],
    "icon_prev": [
        "................",
        "................",
        ".......KK.......",
        "......KYYK......",
        ".....KYWWK......",
        "....KYWWK.......",
        "...KYWWKKKKKKKK.",
        "..KYWWWWWWWWWWYK",
        "..KYGGGGGGGGGGGK",
        "...KGGOKKKKKKKK.",
        "....KGGOK.......",
        ".....KGGOK......",
        "......KOOK......",
        ".......KK.......",
        "................",
        "................",
    ],
    "icon_next": [
        "................",
        "................",
        ".......KK.......",
        "......KYYK......",
        "......KWWYK.....",
        ".......KWWYK....",
        ".KKKKKKKKWWYK...",
        "KYWWWWWWWWWWYK..",
        "KGGGGGGGGGGGYK..",
        ".KKKKKKKKOGGK...",
        ".......KOGGK....",
        "......KOGGK.....",
        "......KOOK......",
        ".......KK.......",
        "................",
        "................",
    ],
    "icon_return": [
        "................",
        "......KK........",
        ".....KCCK.......",
        "....KCWWK.......",
        "...KCWWKKKKKK...",
        "..KCWWWWWWWWCK..",
        "...KCWWKKKKWCCK.",
        "....KCCK...KCCK.",
        ".....KK....KCCK.",
        "...........KCCK.",
        ".....KKKKKKWCCK.",
        ".....KcccccccK..",
        ".....KKKKKKKK...",
        "................",
        "................",
        "................",
    ],
    "icon_close": [
        "................",
        "..KKKKKKKKKKKK..",
        ".KRRRRRRRRRRRRK.",
        ".KRWWrrrrrrWWRK.",
        ".KRrWWrrrrWWrrK.",
        ".KRrrWWrrWWrrrK.",
        ".KRrrrWWWWrrrrK.",
        ".KRrrrWWWWrrrrK.",
        ".KRrrWWrrWWrrrK.",
        ".KRrWWrrrrWWrrK.",
        ".KRWWrrrrrrWWRK.",
        ".KrrrrrrrrrrrrK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
    ],
    "icon_chat_all": [
        "................",
        "..KKKKKKKKKKKK..",
        ".KSSSSSSSSSSSSK.",
        ".KSWWWWWWWWWWWK.",
        ".KSWDDDDDDDDWWK.",
        ".KSWWWWWWWWWWWK.",
        ".KSWDDDDDDWWWWK.",
        ".KSWWWWWWWWWWWK.",
        ".KSSSSSSSSSSSSK.",
        "..KKKKKSSKKKKK..",
        ".....KSSK.......",
        "....KSSK........",
        "....KKK.........",
        "................",
        "................",
        "................",
    ],
    "icon_chat_guild": [
        "................",
        "..KKKKKKKKKKKK..",
        ".KYYYYYYYYYYYYK.",
        ".KYGGGGGGGGGGYK.",
        ".KYGWWWWWWWWGYK.",
        ".KYGGGGGGGGGGYK.",
        ".KYGWWWWWWGGGYK.",
        ".KYGGGGGGGGGGYK.",
        ".KOOOOOOOOOOOOK.",
        "..KKKKKGGKKKKK..",
        ".....KGGK.......",
        "....KOOK........",
        "....KKK.........",
        "................",
        "................",
        "................",
    ],
    "icon_chat_team": [
        "................",
        "..KKKKKKKKKKKK..",
        ".KCCCCCCCCCCCCK.",
        ".KCWWWWWWWWWWCK.",
        ".KCWccccccccWCK.",
        ".KCWWWWWWWWWWCK.",
        ".KCWccccccWWWCK.",
        ".KCWWWWWWWWWWCK.",
        ".KccccccccccccK.",
        "..KKKKKCCKKKKK..",
        ".....KCCK.......",
        "....KccK........",
        "....KKK.........",
        "................",
        "................",
        "................",
    ],
    "icon_toggle_on": [
        "................",
        "................",
        "................",
        "................",
        "..KKKKKKKKKKKK..",
        ".KEEEEEEEEWWWWK.",
        "KEEEEEEEEEWWWWWK",
        "KEeeeeeeeeWWWWWK",
        "KEeeeeeeeeWWWWWK",
        ".KeeeeeeeeWWWWK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
        "................",
        "................",
    ],
    "icon_toggle_off": [
        "................",
        "................",
        "................",
        "................",
        "..KKKKKKKKKKKK..",
        ".KWWWWDDDDDDDDK.",
        "KWWWWWDDDDDDDDDK",
        "KWWWWWDDDDDDDDDK",
        "KWWWWWDDDDDDDDDK",
        ".KWWWWDDDDDDDDK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
        "................",
        "................",
    ],
    "icon_trend_up": [
        "................",
        ".........KKKKKK.",
        "........KEEEEEK.",
        ".........KKEEEK.",
        "........KEEWEEK.",
        ".......KEEWKEEK.",
        "......KEEWKK.KK.",
        ".....KEEWKK.....",
        "....KEEWKK......",
        "...KEEWKK.......",
        "..KEEWKK........",
        ".KEeeKK.........",
        ".KKKK...........",
        "................",
        "................",
        "................",
    ],
    "icon_trend_down": [
        "................",
        ".KKKK...........",
        ".KRrrKK.........",
        "..KRWWKK........",
        "...KRWWKK.......",
        "....KRWWKK......",
        ".....KRWWKK.....",
        "......KRWWKK.KK.",
        ".......KRWWKRRK.",
        "........KRRWRRK.",
        ".........KKRRRK.",
        "........KRRRRRK.",
        ".........KKKKKK.",
        "................",
        "................",
        "................",
    ],
    "icon_trend_flat": [
        "................",
        "................",
        "................",
        "................",
        "..........KK....",
        ".........KSSK...",
        ".KKKKKKKKKWWK...",
        "KSSSSSSSSWWWWK..",
        "KDDDDDDDDWWWWK..",
        ".KKKKKKKKKDDK...",
        ".........KDDK...",
        "..........KK....",
        "................",
        "................",
        "................",
        "................",
    ],
    "icon_rank": [
        "................",
        "................",
        ".KK....KK....KK.",
        "KYYK..KYYK..KYYK",
        "KYGK..KYGK..KYGK",
        "KYGKKKKGGKKKKGYK",
        "KYGGGGGGGGGGGGYK",
        "KYGGRRGGCCGGPPYK",
        "KYGGGGGGGGGGGGYK",
        ".KOOOOOOOOOOOOK.",
        ".KYYYYYYYYYYYYK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
        "................",
    ],
    "icon_vault": [
        "................",
        "..KKKKKKKKKKKK..",
        ".KYYYYYYYYYYYYK.",
        ".KYGGGGGGGGGGYK.",
        ".KYGNNNNNNNNGYK.",
        ".KYGNYYWWYYNGYK.",
        ".KYGNYGGGGYNGYK.",
        ".KYGNYGKKGYNGYK.",
        ".KYGNYYGGYYNGYK.",
        ".KYGNNNNNNNNGYK.",
        ".KYGGGGGGGGGGYK.",
        ".KOOOOOOOOOOOOK.",
        "..KKKKKKKKKKKK..",
        "................",
        "................",
        "................",
    ],
    "icon_friend": [
        "................",
        "..KKKK....KKKK..",
        ".KRRRRK..KRRRRK.",
        "KRWWRRRKKRRRRRRK",
        "KRWRRRRRRRRRRRRK",
        "KRRRRRRRRRRRRRRK",
        "KRRRRRRRRRRRRrrK",
        ".KRRRRRRRRRRrrK.",
        "..KRRRRRRRRrrK..",
        "...KRRRRRRrrK...",
        "....KRRRRrrK....",
        ".....KRRrrK.....",
        "......KrrK......",
        ".......KK.......",
        "................",
        "................",
    ],
}


def build_badge_pill(bg_hex, border_hex, hi_hex, accent_symbol: str) -> Image.Image:
    """Create crisp 11px-tall pixel-art chat/role badge icons."""
    w, h = 15, 11
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    rect(d, 1, 0, w - 2, h - 1, fill=C["outline"])
    rect(d, 0, 1, w - 1, h - 2, fill=C["outline"])
    rect(d, 1, 1, w - 2, h - 2, fill=border_hex)
    rect(d, 2, 2, w - 3, h - 3, fill=bg_hex)
    d.line([(2, 1), (w - 3, 1)], fill=hi_hex)

    # Mini emblem in center (5x5)
    emblems = {
        "crown": [
            "Y.Y.Y",
            "YYYYY",
            "YGYGY",
            "GGGGG",
            ".....",
        ],
        "sword": [
            "...WW",
            "..WW.",
            ".WW..",
            "GY...",
            "G....",
        ],
        "star": [
            "..W..",
            ".WWW.",
            "WWYWW",
            ".WWW.",
            "..W..",
        ],
        "all": [
            ".WWW.",
            "W...W",
            "WWWWW",
            "W...W",
            ".....",
        ],
        "guild": [
            ".YYY.",
            "Y....",
            "Y.YYY",
            ".YYY.",
            ".....",
        ],
        "team": [
            "CCCCC",
            "..C..",
            "..C..",
            "..C..",
            ".....",
        ],
    }
    em = emblems.get(accent_symbol, [])
    for dy, row in enumerate(em):
        for dx, ch in enumerate(row):
            if ch in ICON_PALETTE and ch != ".":
                px(img, 5 + dx, 3 + dy, ICON_PALETTE[ch])
    return img


def build_coin_glyph() -> Image.Image:
    grid = [
        "..KKKK..",
        ".KYYYYK.",
        "KYGWWGYK",
        "KYGWWGYK",
        "KYGGGGYK",
        "KYGGGGYK",
        ".KOOOOK.",
        "..KKKK..",
    ]
    img = Image.new("RGBA", (8, 8), (0, 0, 0, 0))
    for y, row in enumerate(grid):
        for x, ch in enumerate(row):
            if ch in ICON_PALETTE and ch != ".":
                img.putpixel((x, y), ICON_PALETTE[ch])
    return img


def build_heart_glyph() -> Image.Image:
    grid = [
        ".KK...KK.",
        "KRRK.KRRK",
        "KRWRKRWRK",
        "KRRRRRRRK",
        "KRRRRRRRK",
        ".KRRRRrK.",
        "..KRRrK..",
        "...KrK...",
        "....K....",
    ]
    img = Image.new("RGBA", (9, 9), (0, 0, 0, 0))
    for y, row in enumerate(grid):
        for x, ch in enumerate(row):
            if ch in ICON_PALETTE and ch != ".":
                img.putpixel((x, y), ICON_PALETTE[ch])
    return img


def build_resource_pack():
    if RP_DIR.exists():
        import shutil
        shutil.rmtree(RP_DIR)

    tex_gui = RP_DIR / "assets" / "dalmarket" / "textures" / "gui"
    tex_item = RP_DIR / "assets" / "dalmarket" / "textures" / "item" / "ui"
    tex_badge = RP_DIR / "assets" / "dalmarket" / "textures" / "font"
    models_item = RP_DIR / "assets" / "dalmarket" / "models" / "item" / "ui"
    items_def = RP_DIR / "assets" / "dalmarket" / "items" / "ui"
    font_dir = RP_DIR / "assets" / "dalmarket" / "font"

    for p in [tex_gui, tex_item, tex_badge, models_item, items_def, font_dir]:
        ensure_dir(p)

    # 1. pack.mcmeta (Minecraft 26.3 -> pack_format 97)
    pack_meta = {
        "pack": {
            "pack_format": 97,
            "min_format": [97, 0],
            "max_format": [97, 1],
            "description": "§6✦ 달빛상회 (DalMarket 5.0) §7프리미엄 도트 UI 리소스팩 §8[MC 26.3]",
        }
    }
    (RP_DIR / "pack.mcmeta").write_text(json.dumps(pack_meta, ensure_ascii=False, indent=2), encoding="utf-8")

    # 2. GUI textures (8 screens)
    gui_specs = [
        ("gui_hub", "\uE100", 222, 13, build_gui_hub),
        ("gui_shop", "\uE101", 222, 13, build_gui_shop),
        ("gui_market", "\uE102", 222, 13, build_gui_market),
        ("gui_guild", "\uE103", 222, 13, build_gui_guild),
        ("gui_team", "\uE104", 222, 13, build_gui_team),
        ("gui_teleport", "\uE105", 222, 13, build_gui_teleport),
        ("gui_confirm", "\uE106", 168, 13, build_gui_confirm),
        ("gui_settings", "\uE107", 222, 13, build_gui_settings),
        ("gui_friends", "\uE108", 222, 13, build_gui_friends),
    ]

    gui_images = {}
    font_providers = [
        {
            "type": "space",
            "advances": {
                "\uF801": -1,
                "\uF802": -2,
                "\uF804": -4,
                "\uF808": -8,
                "\uF809": -16,
                "\uF80A": -32,
                "\uF80B": -64,
                "\uF80C": -128,
                "\uF821": 1,
                "\uF822": 2,
                "\uF824": 4,
                "\uF828": 8,
            },
        }
    ]

    for name, char, height, ascent, builder in gui_specs:
        im = builder()
        im.save(tex_gui / f"{name}.png")
        gui_images[name] = im
        font_providers.append(
            {
                "type": "bitmap",
                "file": f"dalmarket:gui/{name}.png",
                "ascent": ascent,
                "height": height,
                "chars": [char],
            }
        )

    # 3. Badges & HUD glyphs
    badges = [
        ("badge_admin", "\uE200", 9, 8, build_badge_pill(C["ruby_bg"], C["ruby_dark"], C["ruby"], "star")),
        ("badge_master", "\uE201", 9, 8, build_badge_pill((46, 36, 18, 255), C["gold_dark"], C["gold_hi"], "crown")),
        ("badge_knight", "\uE202", 9, 8, build_badge_pill((20, 32, 58, 255), C["sapphire_dark"], C["sapphire"], "sword")),
        ("badge_all", "\uE203", 9, 8, build_badge_pill((32, 36, 48, 255), C["slate"], C["silver"], "all")),
        ("badge_guild", "\uE204", 9, 8, build_badge_pill((44, 34, 20, 255), C["gold_mid"], C["gold_hi"], "guild")),
        ("badge_team", "\uE205", 9, 8, build_badge_pill((18, 42, 46, 255), C["cyan_dark"], C["cyan"], "team")),
        ("glyph_coin", "\uE206", 8, 7, build_coin_glyph()),
        ("glyph_heart", "\uE207", 9, 8, build_heart_glyph()),
    ]
    for name, char, height, ascent, im in badges:
        im.save(tex_badge / f"{name}.png")
        font_providers.append(
            {
                "type": "bitmap",
                "file": f"dalmarket:font/{name}.png",
                "ascent": ascent,
                "height": height,
                "chars": [char],
            }
        )

    (font_dir / "ui.json").write_text(
        json.dumps({"providers": font_providers}, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    # 4. 16x16 Item Icons + 26.3 item_model definitions
    icon_images = {}
    for name, grid in ICONS.items():
        im = render_icon(grid)
        im.save(tex_item / f"{name}.png")
        icon_images[name] = im

        model_json = {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"dalmarket:item/ui/{name}"},
        }
        (models_item / f"{name}.json").write_text(json.dumps(model_json, indent=2), encoding="utf-8")

        item_def_json = {
            "model": {
                "type": "minecraft:model",
                "model": f"dalmarket:item/ui/{name}",
            }
        }
        (items_def / f"{name}.json").write_text(json.dumps(item_def_json, indent=2), encoding="utf-8")

    # 5. Zip resource pack
    ensure_dir(OUT_ZIP.parent)
    with zipfile.ZipFile(OUT_ZIP, "w", zipfile.ZIP_DEFLATED) as zf:
        for file_path in sorted(RP_DIR.rglob("*")):
            if file_path.is_file():
                zf.write(file_path, file_path.relative_to(RP_DIR).as_posix())

    sha1 = hashlib.sha1(OUT_ZIP.read_bytes()).hexdigest()
    (OUT_ZIP.parent / "DalMarket-ResourcePack-26.3.sha1.txt").write_text(sha1 + "\n", encoding="utf-8")

    # 6. Render 3x pixel-perfect visual mockups for inspection
    render_previews(gui_images, icon_images)

    print(f"Resource pack built: {OUT_ZIP}")
    print(f"SHA-1: {sha1}")
    print(f"GUI screens: {len(gui_specs)}, Icons: {len(ICONS)}, Badges: {len(badges)}")


def load_kr_font(size: int):
    for candidate in [
        "C:/Windows/Fonts/malgunbd.ttf",
        "C:/Windows/Fonts/malgun.ttf",
        "C:/Windows/Fonts/gulim.ttc",
    ]:
        if os.path.exists(candidate):
            return ImageFont.truetype(candidate, size)
    return ImageFont.load_default()


def compose_preview(base_gui: Image.Image, title: str, slot_items: dict[int, Image.Image], out_path: Path):
    """Composite a 3x crisp preview with simulated Minecraft title & placed icons."""
    scale = 3
    canvas = base_gui.copy()
    for slot_idx, icon in slot_items.items():
        r = slot_idx // 9
        c = slot_idx % 9
        x = 8 + c * 18
        y = 18 + r * 18
        canvas.alpha_composite(icon, (x, y))

    # Scale up 3x with Nearest Neighbor to preserve crisp pixel art
    big = canvas.resize((canvas.width * scale, canvas.height * scale), Image.Resampling.NEAREST)
    # Add dark showcase backdrop with subtle margin
    pad = 24
    frame = Image.new("RGBA", (big.width + pad * 2, big.height + pad * 2), (9, 11, 18, 255))
    frame.alpha_composite(big, (pad, pad))

    d = ImageDraw.Draw(frame)
    font = load_kr_font(18)
    # Simulated Minecraft title text at (8, 6) scaled 3x
    tx = pad + 8 * scale
    ty = pad + 5 * scale
    d.text((tx + 2, ty + 2), title, font=font, fill=(10, 12, 20, 255))
    d.text((tx, ty), title, font=font, fill=(248, 224, 150, 255))

    frame.save(out_path)


def render_previews(gui_images, icon_images):
    ensure_dir(PREVIEW_DIR)

    # 1. Hub Menu Preview
    compose_preview(
        gui_images["gui_hub"],
        "달빛상회 통합 메뉴",
        {
            0: icon_images["icon_wallet"],
            4: icon_images["icon_rank"],
            8: icon_images["icon_mail"],
            19: icon_images["icon_shop"],
            20: icon_images["icon_auction"],
            21: icon_images["icon_usershop"],
            23: icon_images["icon_guild"],
            24: icon_images["icon_team"],
            25: icon_images["icon_tpa"],
            37: icon_images["icon_home"],
            38: icon_images["icon_friend"],
            40: icon_images["icon_back"],
            42: icon_images["icon_chat_all"],
            43: icon_images["icon_settings"],
            45: icon_images["icon_wallet"],
            49: icon_images["icon_settings"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_hub.png",
    )

    # 2. Shop Preview
    compose_preview(
        gui_images["gui_shop"],
        "변동시세 상점 · 광물",
        {
            0: icon_images["icon_wallet"],
            2: icon_images["icon_shop"],
            3: icon_images["icon_usershop"],
            4: icon_images["icon_home"],
            5: icon_images["icon_summon"],
            6: icon_images["icon_rank"],
            8: icon_images["icon_trend_up"],
            10: icon_images["icon_trend_up"],
            11: icon_images["icon_trend_down"],
            12: icon_images["icon_trend_flat"],
            13: icon_images["icon_wallet"],
            14: icon_images["icon_vault"],
            45: icon_images["icon_return"],
            48: icon_images["icon_prev"],
            49: icon_images["icon_wallet"],
            50: icon_images["icon_next"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_shop.png",
    )

    # 3. Guild Preview
    compose_preview(
        gui_images["gui_guild"],
        "달빛 길드 · Lv.5",
        {
            0: icon_images["icon_guild"],
            2: icon_images["icon_rank"],
            4: icon_images["icon_vault"],
            6: icon_images["icon_summon"],
            8: icon_images["icon_chat_guild"],
            37: icon_images["icon_wallet"],
            39: icon_images["icon_vault"],
            41: icon_images["icon_summon"],
            43: icon_images["icon_chat_guild"],
            45: icon_images["icon_return"],
            49: icon_images["icon_settings"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_guild.png",
    )

    # 4. Knight Summon Confirm Popup Preview (3-row)
    compose_preview(
        gui_images["gui_confirm"],
        "길드기사 소환 요청",
        {
            11: icon_images["icon_accept"],
            13: icon_images["icon_summon"],
            15: icon_images["icon_decline"],
        },
        PREVIEW_DIR / "preview_confirm.png",
    )

    # 5. Friends Preview
    compose_preview(
        gui_images["gui_friends"],
        "친구 관리 · 내 친구",
        {
            0: icon_images["icon_friend"],
            2: icon_images["icon_friend"],
            4: icon_images["icon_mail"],
            6: icon_images["icon_accept"],
            8: icon_images["icon_settings"],
            10: icon_images["icon_friend"],
            11: icon_images["icon_friend"],
            12: icon_images["icon_friend"],
            45: icon_images["icon_return"],
            48: icon_images["icon_prev"],
            49: icon_images["icon_friend"],
            50: icon_images["icon_next"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_friends.png",
    )

    # 6. Market (Auction & UserShop) Preview
    compose_preview(
        gui_images["gui_market"],
        "거래소 · 경매장",
        {
            0: icon_images["icon_wallet"],
            2: icon_images["icon_auction"],
            3: icon_images["icon_usershop"],
            5: icon_images["icon_shop"],
            6: icon_images["icon_mail"],
            8: icon_images["icon_settings"],
            10: icon_images["icon_summon"],
            11: icon_images["icon_rank"],
            12: icon_images["icon_guild"],
            13: icon_images["icon_vault"],
            45: icon_images["icon_return"],
            47: icon_images["icon_prev"],
            51: icon_images["icon_next"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_market.png",
    )

    # 7. Team Preview
    compose_preview(
        gui_images["gui_team"],
        "팀 (파티) · 좌표 공유",
        {
            0: icon_images["icon_team"],
            4: icon_images["icon_settings"],
            8: icon_images["icon_chat_team"],
            10: icon_images["icon_rank"],
            12: icon_images["icon_team"],
            14: icon_images["icon_team"],
            16: icon_images["icon_team"],
            45: icon_images["icon_return"],
            47: icon_images["icon_accept"],
            49: icon_images["icon_chat_team"],
            51: icon_images["icon_decline"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_team.png",
    )

    # 8. Teleport (Home & TPA) Preview
    compose_preview(
        gui_images["gui_teleport"],
        "홈 & TPA 빠른 이동",
        {
            0: icon_images["icon_accept"],
            2: icon_images["icon_home"],
            6: icon_images["icon_tpa"],
            8: icon_images["icon_back"],
            9: icon_images["icon_home"],
            10: icon_images["icon_home"],
            11: icon_images["icon_home"],
            14: icon_images["icon_tpa"],
            15: icon_images["icon_tpa"],
            16: icon_images["icon_tpa"],
            45: icon_images["icon_return"],
            49: icon_images["icon_accept"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_teleport.png",
    )

    # 9. Settings & Chat Preview
    compose_preview(
        gui_images["gui_settings"],
        "채팅 채널 & 개인 설정",
        {
            11: icon_images["icon_chat_all"],
            13: icon_images["icon_chat_guild"],
            15: icon_images["icon_chat_team"],
            29: icon_images["icon_toggle_on"],
            31: icon_images["icon_toggle_on"],
            33: icon_images["icon_toggle_off"],
            45: icon_images["icon_return"],
            49: icon_images["icon_chat_all"],
            53: icon_images["icon_close"],
        },
        PREVIEW_DIR / "preview_settings.png",
    )


if __name__ == "__main__":
    build_resource_pack()
