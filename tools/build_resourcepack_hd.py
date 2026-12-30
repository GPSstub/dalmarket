#!/usr/bin/env python3
"""
DalMarket 6.0.3 (달빛상회) 4x Retina HD Subculture / Anime RPG Resource Pack Builder
Target: Minecraft 26.3 (Resource Pack Format 97 / [97, 0]..[97, 1])

256x222 Extended Canvas (4x Retina HD: 1024x888, 3-row popup: 1024x672):
  - Left 80px (320px HD): Anime mascot "Luna" standing illustration with starry lavender-sakura
    aura and contextual Korean dialogue card (Blue Archive / Genshin / Star Rail lobby feel).
  - Right 176px (704px HD): Exact 1:1 Minecraft ChestMenu alignment with rose-gold frames,
    pastel glassmorphism wide cards, floating sakura petals, and 4-point starlight sparkles.
"""

import hashlib
import json
import math
import os
import random
import shutil
import zipfile
from collections import deque
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
BRAIN_DIR = Path(r"C:\Users\gbust\.gemini\antigravity\brain\28ee0dbd-7419-420d-bdb6-da7d64697774")
AI_DIR = ROOT / "resourcepack" / "ai_assets"
RP_DIR = ROOT / "resourcepack" / "src"
OUT_ZIP = ROOT / "resourcepack" / "DalMarket-ResourcePack-26.3.zip"
PREVIEW_DIR = ROOT / "resourcepack" / "previews"
ARTIFACT_PREVIEW_DIR = ROOT / "resourcepack" / "review_previews"

SCALE = 4          # 4x Retina HD
SIDE_W = 80        # 80px left extension for anime mascot standing panel (320px HD)
MAIN_W = 176       # Vanilla chest width (704px HD)
TOTAL_W = SIDE_W + MAIN_W  # 256px (1024px HD)
ICON_SIZE = 128


def ensure_dir(p: Path):
    p.mkdir(parents=True, exist_ok=True)


def load_font(size: int, bold: bool = True):
    candidates = (
        ["C:/Windows/Fonts/malgunbd.ttf", "C:/Windows/Fonts/malgun.ttf"]
        if bold
        else ["C:/Windows/Fonts/malgun.ttf", "C:/Windows/Fonts/malgunbd.ttf"]
    )
    for c in candidates:
        if os.path.exists(c):
            return ImageFont.truetype(c, size)
    for c in ["/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc" if bold else "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"]:
        if os.path.exists(c): return ImageFont.truetype(c,size)
    return ImageFont.load_default()


def stage_ai_assets():
    ensure_dir(AI_DIR)
    mapping = {
        "bg_panel_hd.jpg": "bg_panel_hd_1798464223766.jpg",
        "icons_sheet_1.jpg": "icons_sheet_1_1798464223854.jpg",
        "icons_sheet_2.jpg": "icons_sheet_2_1798464225172.jpg",
        "icons_achievements.jpg": "rpg_achievement_icon_sheet_1798532332341.jpg",
        "mascot_luna.jpg": "dalmarket_shopkeeper_portrait_1798465514513.jpg",
    }
    paths = {}
    for dst_name, src_name in mapping.items():
        dst = AI_DIR / dst_name
        src = BRAIN_DIR / src_name
        if not dst.exists():
            try:
                if src.exists():
                    shutil.copy2(src, dst)
            except PermissionError:
                pass
        if not dst.exists():
            raise FileNotFoundError(f"Missing Nano Banana asset: {dst}")
        paths[dst_name] = dst
    return paths


def remove_black_bg_floodfill(img: Image.Image, threshold: int = 20, soft_band: int = 22) -> Image.Image:
    rgba = img.convert("RGBA")
    w, h = rgba.size
    px = rgba.load()
    visited = [[False] * w for _ in range(h)]
    bg_mask = [[False] * w for _ in range(h)]
    q = deque()

    def lum(r, g, b):
        return max(r, g, b)

    for x in range(w):
        for y in (0, h - 1):
            r, g, b, _ = px[x, y]
            if lum(r, g, b) <= threshold + soft_band:
                visited[y][x] = True
                q.append((x, y))
    for y in range(h):
        for x in (0, w - 1):
            if not visited[y][x]:
                r, g, b, _ = px[x, y]
                if lum(r, g, b) <= threshold + soft_band:
                    visited[y][x] = True
                    q.append((x, y))

    while q:
        cx, cy = q.popleft()
        bg_mask[cy][cx] = True
        for nx, ny in ((cx - 1, cy), (cx + 1, cy), (cx, cy - 1), (cx, cy + 1)):
            if 0 <= nx < w and 0 <= ny < h and not visited[ny][nx]:
                r, g, b, _ = px[nx, ny]
                if lum(r, g, b) <= threshold:
                    visited[ny][nx] = True
                    q.append((nx, ny))

    for y in range(h):
        for x in range(w):
            r, g, b, _ = px[x, y]
            if bg_mask[y][x]:
                px[x, y] = (0, 0, 0, 0)
            else:
                near_bg = any(
                    0 <= x + dx < w and 0 <= y + dy < h and bg_mask[y + dy][x + dx]
                    for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1))
                )
                if near_bg:
                    v = lum(r, g, b)
                    if v < threshold + soft_band:
                        alpha = int(max(0, min(255, (v - threshold) / max(1, soft_band) * 255)))
                        px[x, y] = (r, g, b, alpha)
    return rgba


def crop_and_center_icon(cell: Image.Image, out_size: int = ICON_SIZE, pad_ratio: float = 0.06) -> Image.Image:
    cleaned = remove_black_bg_floodfill(cell, threshold=22, soft_band=24)
    bbox = cleaned.getbbox()
    if not bbox:
        return Image.new("RGBA", (out_size, out_size), (0, 0, 0, 0))
    cropped = cleaned.crop(bbox)
    cw, ch = cropped.size
    inner = int(out_size * (1.0 - pad_ratio * 2))
    scale = min(inner / max(1, cw), inner / max(1, ch))
    nw, nh = max(1, int(round(cw * scale))), max(1, int(round(ch * scale)))
    resized = cropped.resize((nw, nh), Image.Resampling.LANCZOS)
    canvas = Image.new("RGBA", (out_size, out_size), (0, 0, 0, 0))
    canvas.alpha_composite(resized, ((out_size - nw) // 2, (out_size - nh) // 2))
    return canvas


def extract_mascot(mascot_path: Path) -> Image.Image:
    raw = Image.open(mascot_path).convert("RGB")
    cleaned = remove_black_bg_floodfill(raw, threshold=18, soft_band=20)
    bbox = cleaned.getbbox()
    return cleaned.crop(bbox) if bbox else cleaned


def tint_icon(img: Image.Image, mult: tuple[float, float, float]) -> Image.Image:
    out = img.copy()
    px = out.load()
    for y in range(out.height):
        for x in range(out.width):
            r, g, b, a = px[x, y]
            if a > 0:
                px[x, y] = (min(255, int(r * mult[0])), min(255, int(g * mult[1])), min(255, int(b * mult[2])), a)
    return out


def draw_modern_arrow(left: bool) -> Image.Image:
    im = Image.new("RGBA", (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.ellipse([14, 14, 114, 114], fill=(42, 30, 68, 225), outline=(248, 198, 224, 240), width=4)
    pts = [(74, 36), (44, 64), (74, 92)] if left else [(54, 36), (84, 64), (54, 92)]
    d.line(pts, fill=(255, 238, 248, 255), width=12, joint="curve")
    return im


def draw_modern_toggle(on: bool) -> Image.Image:
    im = Image.new("RGBA", (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    track_fill = (244, 114, 182, 240) if on else (62, 56, 88, 235)
    track_border = (253, 224, 240, 255) if on else (148, 138, 180, 220)
    d.rounded_rectangle([8, 34, 120, 94], radius=30, fill=track_fill, outline=track_border, width=4)
    kx = 88 if on else 40
    d.ellipse([kx - 22, 64 - 22, kx + 22, 64 + 22], fill=(255, 252, 255, 255), outline=(248, 220, 238, 255), width=2)
    return im


def draw_modern_trend(kind: str) -> Image.Image:
    im = Image.new("RGBA", (ICON_SIZE, ICON_SIZE), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if kind == "up":
        d.ellipse([14, 14, 114, 114], fill=(22, 58, 48, 230), outline=(110, 231, 183, 245), width=4)
        d.line([(36, 84), (58, 62), (70, 72), (92, 42)], fill=(110, 231, 183, 255), width=9, joint="curve")
        d.polygon([(94, 38), (74, 42), (90, 58)], fill=(110, 231, 183, 255))
    elif kind == "down":
        d.ellipse([14, 14, 114, 114], fill=(68, 24, 44, 230), outline=(251, 113, 133, 245), width=4)
        d.line([(36, 44), (58, 66), (70, 56), (92, 86)], fill=(251, 113, 133, 255), width=9, joint="curve")
        d.polygon([(94, 90), (74, 86), (90, 70)], fill=(251, 113, 133, 255))
    else:
        d.ellipse([14, 14, 114, 114], fill=(42, 38, 68, 230), outline=(196, 181, 253, 235), width=4)
        d.line([(34, 64), (94, 64)], fill=(233, 213, 255, 255), width=10)
    return im


def extract_ai_icons(sheet1_path: Path, sheet2_path: Path, ach_sheet_path: Path | None = None) -> dict[str, Image.Image]:
    s1 = Image.open(sheet1_path).convert("RGB")
    s2 = Image.open(sheet2_path).convert("RGB")
    names_1 = [
        "icon_shop", "icon_auction", "icon_usershop",
        "icon_guild", "icon_team", "icon_friend",
        "icon_home", "icon_tpa", "icon_back",
    ]
    names_2 = [
        "icon_wallet", "icon_rank", "icon_mail",
        "icon_summon", "icon_accept", "icon_decline",
        "icon_chat_all", "icon_settings", "icon_return",
    ]
    icons: dict[str, Image.Image] = {}
    for sheet, names in ((s1, names_1), (s2, names_2)):
        sw, sh = sheet.size
        cw, ch = sw / 3.0, sh / 3.0
        for idx, name in enumerate(names):
            r, c = divmod(idx, 3)
            x0, y0 = int(c * cw + cw * 0.03), int(r * ch + ch * 0.03)
            x1, y1 = int((c + 1) * cw - cw * 0.03), int((r + 1) * ch - ch * 0.03)
            icons[name] = crop_and_center_icon(sheet.crop((x0, y0, x1, y1)))

    if ach_sheet_path is not None and ach_sheet_path.exists():
        ach_sheet = Image.open(ach_sheet_path).convert("RGB")
        ach_names = [
            "ach_warden_barehand", "ach_netherite_beacon", "ach_wealth_10m", "ach_all_trim_netherite",
            "ach_diamond_blocks_1728", "ach_wither_1000", "ach_mine_5m", "ach_iron_blocks_1728",
            "ach_ladder_clutch_300", "ach_killstreak_100", "ach_giant_slayer_10m", "ach_perm_level_300",
            "ach_all_legend",
        ]
        sw, sh = ach_sheet.size
        cw, ch = sw / 4.0, sh / 4.0
        for idx, name in enumerate(ach_names):
            r, c = divmod(idx, 4)
            x0, y0 = int(c * cw + cw * 0.015), int(r * ch + ch * 0.015)
            x1, y1 = int((c + 1) * cw - cw * 0.015), int((r + 1) * ch - ch * 0.015)
            icons[name] = crop_and_center_icon(ach_sheet.crop((x0, y0, x1, y1)), pad_ratio=0.04)

    icons["invisible"] = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    icons["icon_vault"] = tint_icon(icons["icon_usershop"], (1.12, 1.02, 0.92))
    icons["icon_chat_guild"] = tint_icon(icons["icon_chat_all"], (1.15, 0.96, 0.65))
    icons["icon_chat_team"] = tint_icon(icons["icon_chat_all"], (0.75, 1.10, 1.18))
    icons["icon_close"] = icons["icon_decline"].copy()
    icons["icon_prev"] = draw_modern_arrow(left=True)
    icons["icon_next"] = draw_modern_arrow(left=False)
    icons["icon_toggle_on"] = draw_modern_toggle(on=True)
    icons["icon_toggle_off"] = draw_modern_toggle(on=False)
    icons["icon_trend_up"] = draw_modern_trend("up")
    icons["icon_trend_down"] = draw_modern_trend("down")
    icons["icon_trend_flat"] = draw_modern_trend("flat")
    return icons


# ---------------------------------------------------------------------------
# Subculture Decorative Effects (Sparkles, Sakura Petals, Starry Lavender Backdrop)
# ---------------------------------------------------------------------------
def draw_sparkle(d: ImageDraw.ImageDraw, cx: int, cy: int, r: int, color):
    """Draw a crisp anime 4-point diamond star sparkle."""
    pts = [
        (cx, cy - r),
        (cx + max(1, r // 4), cy - max(1, r // 4)),
        (cx + r, cy),
        (cx + max(1, r // 4), cy + max(1, r // 4)),
        (cx, cy + r),
        (cx - max(1, r // 4), cy + max(1, r // 4)),
        (cx - r, cy),
        (cx - max(1, r // 4), cy - max(1, r // 4)),
    ]
    d.polygon(pts, fill=color)


def draw_sakura_petal(layer: Image.Image, cx: int, cy: int, size: int, angle_deg: float, alpha: int = 165):
    """Draw a delicate floating pastel cherry blossom petal."""
    p = Image.new("RGBA", (size * 3, size * 3), (0, 0, 0, 0))
    d = ImageDraw.Draw(p)
    c = size * 3 // 2
    d.ellipse([c - size, c - int(size * 0.55), c + size, c + int(size * 0.55)], fill=(255, 196, 226, alpha))
    d.ellipse([c - int(size * 0.6), c - int(size * 0.3), c + int(size * 0.5), c + int(size * 0.3)], fill=(255, 228, 242, min(255, alpha + 35)))
    rot = p.rotate(angle_deg, resample=Image.Resampling.BICUBIC, expand=True)
    layer.alpha_composite(rot, (cx - rot.width // 2, cy - rot.height // 2))


def slot_rect(r0: int, c0: int, r1: int = None, c1: int = None, pad: int = 4) -> tuple[int, int, int, int]:
    """Exact 4x HD bounding box inside the RIGHT main container (offset by SIDE_W)."""
    if r1 is None:
        r1 = r0
    if c1 is None:
        c1 = c0
    ox = SIDE_W * SCALE
    x0 = ox + (7 + c0 * 18) * SCALE + pad
    y0 = (17 + r0 * 18) * SCALE + pad
    x1 = ox + (7 + (c1 + 1) * 18) * SCALE - pad - 1
    y1 = (17 + (r1 + 1) * 18) * SCALE - pad - 1
    return x0, y0, x1, y1


def create_anime_base_container(mascot: Image.Image, rows: int = 6,
                                accent_rgb=(244, 168, 212),
                                dialogue: str = "어서 오세요! 좋은 거래 되세요 ✦",
                                seed: int = 42) -> Image.Image:
    """
    Build a 256-wide (1024px HD) Subculture RPG UI:
      Left 320px: Mascot Luna standing sprite + glowing lavender-pink aura + dialogue bubble!
      Right 704px: Starry twilight-lavender glass panel with rose-gold filigree border.
    """
    w = TOTAL_W * SCALE  # 1024
    h = (222 if rows == 6 else 168) * SCALE  # 888 or 672
    ox = SIDE_W * SCALE  # 320
    mw = MAIN_W * SCALE  # 704

    canvas = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    # --- 1. Right Main Panel: Starry Twilight-Lavender-Rose Gradient ---
    panel = Image.new("RGBA", (mw, h), (0, 0, 0, 0))
    pd = ImageDraw.Draw(panel)
    for y in range(h):
        t = y / max(1, h - 1)
        # Dreamy anime twilight gradient (#26224A -> #1E1C3D -> #2C2048)
        r = int(38 * (1 - t) + 42 * t + 8 * math.sin(t * math.pi))
        g = int(34 * (1 - t) + 30 * t + 6 * math.sin(t * math.pi))
        b = int(76 * (1 - t) + 74 * t + 14 * math.sin(t * math.pi))
        pd.line([(0, y), (mw - 1, y)], fill=(r, g, b, 242))

    # Soft pink/lavender radial moonlight glow in upper-right corner
    glow = Image.new("RGBA", (mw, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    ar, ag, ab = accent_rgb
    gd.ellipse([mw - 320, -100, mw + 120, 340], fill=(ar, ag, ab, 48))
    gd.ellipse([-80, h - 280, 260, h + 80], fill=(167, 139, 250, 42))
    glow = glow.filter(ImageFilter.GaussianBlur(48))
    panel.alpha_composite(glow)

    # Round panel corners + sleek rose-gold & crystal double border
    mask = Image.new("L", (mw, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, mw - 1, h - 1], radius=22, fill=255)
    panel.putalpha(mask)

    border_layer = Image.new("RGBA", (mw, h), (0, 0, 0, 0))
    bd = ImageDraw.Draw(border_layer)
    # Outer rose-gold metallic border
    bd.rounded_rectangle([2, 2, mw - 3, h - 3], radius=21, outline=(248, 206, 224, 220), width=3)
    bd.rounded_rectangle([8, 8, mw - 9, h - 9], radius=17, outline=(242, 204, 152, 130), width=2)
    # Header bar
    bd.rounded_rectangle([14, 12, mw - 15, 58], radius=12, fill=(255, 240, 250, 22))
    bd.line([(20, 60), (mw - 20, 60)], fill=(248, 198, 224, 165), width=2)
    # Subtle starry sparkles & sakura petals in margins
    rng = random.Random(seed)
    for sx, sy, sr in [(mw - 42, 34, 10), (mw - 68, 26, 6), (mw - 28, 52, 5), (42, h - 34, 7), (mw - 36, h - 36, 9)]:
        draw_sparkle(bd, sx, sy, sr, (255, 244, 214, 215))
    for _ in range(5):
        draw_sakura_petal(border_layer, rng.randint(40, mw - 40), rng.randint(68, h - 40), rng.randint(7, 11), rng.randint(0, 360), alpha=65)

    # Bottom player inventory tray (clean & airy)
    inv_top = (139 if rows == 6 else 85) * SCALE
    div_y = inv_top - 48
    bd.line([(24, div_y), (mw - 24, div_y)], fill=(248, 198, 224, 95), width=2)
    bd.rounded_rectangle([24, inv_top - 6, mw - 25, h - 18], radius=14, fill=(20, 18, 42, 145), outline=(232, 196, 232, 65), width=2)

    for r in range(3):
        for c in range(9):
            draw_item_slot(border_layer, (7 + c * 18) * SCALE, inv_top + r * 18 * SCALE, subtle=True)
    hotbar_y = inv_top + 58 * SCALE
    for c in range(9):
        draw_item_slot(border_layer, (7 + c * 18) * SCALE, hotbar_y, subtle=True)

    panel.alpha_composite(border_layer)
    canvas.alpha_composite(panel, (ox, 0))

    # --- 2. Left Extended Mascot Stage (x = 0..320) ---
    # Soft translucent anime character halo behind Luna
    aura = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ad = ImageDraw.Draw(aura)
    ad.ellipse([24, h // 2 - 220, 326, h // 2 + 180], fill=(216, 180, 254, 78))
    ad.ellipse([54, h // 2 - 160, 296, h // 2 + 120], fill=(249, 168, 212, 62))
    aura = aura.filter(ImageFilter.GaussianBlur(36))
    canvas.alpha_composite(aura)

    # Scale & place Luna gracefully on left side (slightly overlapping main panel's left border for depth!)
    target_h = int(h * (0.76 if rows == 6 else 0.84))
    scale_m = target_h / mascot.height
    mw_m = int(mascot.width * scale_m)
    mh_m = int(mascot.height * scale_m)
    luna_resized = mascot.resize((mw_m, mh_m), Image.Resampling.LANCZOS)
    lx = max(0, (ox + 28 - mw_m) // 2)
    ly = h - mh_m - (128 if rows == 6 else 96)
    canvas.alpha_composite(luna_resized, (lx, max(12, ly)))

    # Floating sparkles & sakura petals around Luna
    deco = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    dd = ImageDraw.Draw(deco)
    draw_sparkle(dd, 44, 110, 12, (255, 240, 196, 235))
    draw_sparkle(dd, 276, 86, 9, (255, 214, 238, 220))
    draw_sparkle(dd, 36, h - 220, 8, (196, 232, 255, 210))
    draw_sakura_petal(deco, 58, 175, 10, 25, alpha=160)
    draw_sakura_petal(deco, 268, 240, 9, -35, alpha=145)
    draw_sakura_petal(deco, 48, h - 175, 11, 55, alpha=150)

    # Anime character nameplate & dialogue bubble at bottom-left!
    bx0, by0, bx1, by1 = 14, h - 126, ox - 8, h - 16
    dd.rounded_rectangle([bx0, by0, bx1, by1], radius=16, fill=(28, 24, 56, 232), outline=(248, 198, 224, 220), width=2)
    # Name pill ("✦ 루나 · 달빛 안내원")
    dd.rounded_rectangle([bx0 + 14, by0 - 15, bx0 + 188, by0 + 13], radius=12, fill=(236, 132, 186, 245), outline=(255, 236, 246, 255), width=2)
    f_name = load_font(15, bold=True)
    dd.text((bx0 + 26, by0 - 11), "★ 루나 · 달빛상회", font=f_name, fill=(255, 252, 255, 255))

    # Dialogue text (auto-wrap at ~14 chars)
    f_dlg = load_font(16, bold=True)
    lines = wrap_kr(dialogue, 14)
    for idx, ln in enumerate(lines[:3]):
        dd.text((bx0 + 16, by0 + 24 + idx * 24), ln, font=f_dlg, fill=(248, 244, 255, 250))

    canvas.alpha_composite(deco)
    return canvas


def wrap_kr(text: str, max_chars: int) -> list[str]:
    words = text.split(" ")
    lines, cur = [], ""
    for w in words:
        if len(cur) + len(w) + (1 if cur else 0) <= max_chars:
            cur = (cur + " " + w).strip()
        else:
            if cur:
                lines.append(cur)
            cur = w
    if cur:
        lines.append(cur)
    return lines


def draw_item_slot(img: Image.Image, x: int, y: int, subtle: bool = False, accent=None):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    x0, y0, x1, y1 = x + 3, y + 3, x + 68, y + 68
    if subtle:
        d.rounded_rectangle([x0, y0, x1, y1], radius=10, fill=(32, 28, 62, 145), outline=(220, 196, 240, 62), width=2)
    elif accent:
        ar, ag, ab = accent
        d.rounded_rectangle([x0, y0, x1, y1], radius=11, fill=(ar // 4, ag // 4, ab // 4, 190), outline=(ar, ag, ab, 220), width=2)
    else:
        d.rounded_rectangle([x0, y0, x1, y1], radius=11, fill=(36, 32, 68, 185), outline=(216, 192, 240, 105), width=2)
    img.alpha_composite(layer)


def draw_wide_button(img: Image.Image, r0: int, c0: int, r1: int, c1: int,
                     icon: Image.Image, title: str, subtitle: str = None,
                     accent=(248, 184, 218), fill_rgb=(42, 34, 76), hero: bool = False):
    """Bright, dreamy anime-RPG wide card with pastel glass sheen & sparkle accent."""
    x0, y0, x1, y1 = slot_rect(r0, c0, r1, c1, pad=5)
    bw, bh = x1 - x0, y1 - y0
    ar, ag, ab = accent
    fr, fg, fb = fill_rgb

    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    # Glassy anime card body
    d.rounded_rectangle([x0, y0, x1, y1], radius=15, fill=(fr, fg, fb, 215), outline=(ar, ag, ab, 205), width=2)
    # Soft pearlescent top sheen
    d.rounded_rectangle([x0 + 3, y0 + 3, x1 - 3, y0 + min(30, bh // 3)], radius=12, fill=(255, 245, 255, 26))
    # Subtle diagonal anime ribbon highlight
    d.polygon([(x1 - 46, y0 + 2), (x1 - 16, y0 + 2), (x1 - 2, y0 + 18), (x1 - 2, y0 + 42)], fill=(ar, ag, ab, 40))

    if hero:
        d.rounded_rectangle([x0 + 32, y0 + 2, x1 - 32, y0 + 6], radius=2, fill=(ar, ag, ab, 240))
        draw_sparkle(d, x1 - 18, y0 + 18, 6, (255, 246, 224, 225))
    else:
        d.rounded_rectangle([x0 + 3, y0 + 12, x0 + 7, y1 - 12], radius=2, fill=(ar, ag, ab, 240))
        draw_sparkle(d, x1 - 14, y0 + 14, 4, (255, 246, 224, 200))

    img.alpha_composite(layer)

    d_text = ImageDraw.Draw(img)
    if icon is None:
        f_title = load_font(min(29, max(17, (bw-22)//max(len(title),1))), bold=True)
        d_text.text((x0 + bw // 2, y0 + bh // 2), title, anchor="mm", font=f_title, fill=(255,252,255,255))
    elif hero:
        y0 += max(0, (bh - (128 if subtitle else 112)) // 2)
        ic_sz = 68
        ic = icon.resize((ic_sz, ic_sz), Image.Resampling.LANCZOS)
        img.alpha_composite(ic, (x0 + (bw - ic_sz) // 2, y0 + 10))
        f_title = load_font(20, bold=True)
        tb = d_text.textbbox((0, 0), title, font=f_title)
        d_text.text((x0 + (bw - (tb[2] - tb[0])) // 2, y0 + 82), title, font=f_title, fill=(255, 252, 255, 255))
        if subtitle:
            f_sub = load_font(14, bold=False)
            sb = d_text.textbbox((0, 0), subtitle, font=f_sub)
            d_text.text((x0 + (bw - (sb[2] - sb[0])) // 2, y0 + 108), subtitle, font=f_sub, fill=(224, 212, 246, 245))
    else:
        ic_sz = min(46, bh - 14)
        ic = icon.resize((ic_sz, ic_sz), Image.Resampling.LANCZOS)
        ix, iy = x0 + 14, y0 + (bh - ic_sz) // 2
        img.alpha_composite(ic, (ix, iy))
        tx = ix + ic_sz + 10
        f_title = load_font(18 if bw >= 180 else 16, bold=True)
        if subtitle:
            d_text.text((tx, y0 + bh // 2 - 20), title, font=f_title, fill=(255, 252, 255, 255))
            f_sub = load_font(13, bold=False)
            d_text.text((tx, y0 + bh // 2 + 4), subtitle, font=f_sub, fill=(218, 206, 242, 240))
        else:
            tb = d_text.textbbox((0, 0), title, font=f_title)
            d_text.text((tx, y0 + (bh - (tb[3] - tb[1])) // 2 - 2), title, font=f_title, fill=(255, 252, 255, 255))


def draw_tab_pill(img: Image.Image, r: int, c: int, label: str, accent=(248, 198, 224)):
    x0, y0, x1, y1 = slot_rect(r, c, r, c, pad=3)
    ar, ag, ab = accent
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.rounded_rectangle([x0, y0, x1, y1], radius=11, fill=(44, 36, 78, 215), outline=(ar, ag, ab, 200), width=2)
    d.rounded_rectangle([x0 + 2, y1 - 18, x1 - 2, y1 - 1], radius=6, fill=(24, 18, 46, 230))
    f = load_font(12, bold=True)
    bb = d.textbbox((0, 0), label, font=f)
    d.text((x0 + (x1 - x0 - (bb[2] - bb[0])) // 2, y1 - 17), label, font=f, fill=(255, 236, 248, 255))
    img.alpha_composite(layer)


# ---------------------------------------------------------------------------
# 9 Subculture / Anime RPG HD Screens
# ---------------------------------------------------------------------------
def build_anime_hub(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(158,190,239),dialogue="아이콘에 마우스를 올려 자세한 내용을 확인하세요.",seed=1)
    cards=[
      (0,0,1,4,"icon_rank","랭킹"),(2,0,3,4,"icon_shop","상점"),
      (0,5,2,8,"icon_guild","길드"),(3,5,4,8,"icon_home","마이홈"),
      (5,0,5,2,"icon_mail","우편"),(5,3,5,5,"icon_rank","출석"),(5,6,5,8,"icon_settings","설정")]
    for r0,c0,r1,c1,ico,title in cards:
        draw_wide_button(img,r0,c0,r1,c1,icons[ico],title,accent=(158,190,239),fill_rgb=(30,43,67),hero=r1>r0)
    for c0,c1,label in [(0,1,"길드"),(2,2,"전체"),(3,4,"팀")]:
        draw_wide_button(img,4,c0,4,c1,None,label,accent=(167,193,228),fill_rgb=(35,48,70))
    return img


def build_anime_shop(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(253, 216, 146),
                                      dialogue="지금 시세가 실시간으로 변하고 있어요!", seed=2)
    draw_tab_pill(img, 0, 0, "내 지갑", accent=(253, 224, 148))
    for c, lbl in [(2, "광물"), (3, "농산물"), (4, "건축"), (5, "몬스터"), (6, "특수")]:
        draw_tab_pill(img, 0, c, lbl, accent=(248, 198, 224))
    draw_tab_pill(img, 0, 8, "시세안내", accent=(125, 211, 252))

    x0, y0, x1, y1 = slot_rect(1, 1, 4, 7, pad=-6)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(248, 206, 224, 115), width=2)
    img.alpha_composite(layer)
    ox = SIDE_W * SCALE
    for r in range(1, 5):
        for c in range(1, 8):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_item_slot(img, ox + (7 + 3 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(253, 224, 148))
    draw_item_slot(img, ox + (7 + 5 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def build_anime_market(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(216, 180, 254),
                                      dialogue="멋진 희귀 매물을 찾아볼까요? ★", seed=3)
    draw_tab_pill(img, 0, 0, "내 지갑", accent=(253, 224, 148))
    draw_tab_pill(img, 0, 2, "경매장", accent=(253, 216, 146))
    draw_tab_pill(img, 0, 3, "유저상점", accent=(125, 211, 252))
    draw_tab_pill(img, 0, 5, "내 매물", accent=(216, 180, 254))
    draw_tab_pill(img, 0, 6, "우편함", accent=(110, 231, 183))
    draw_tab_pill(img, 0, 8, "등록법", accent=(248, 198, 224))

    x0, y0, x1, y1 = slot_rect(1, 1, 4, 7, pad=-6)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(216, 180, 254, 120), width=2)
    img.alpha_composite(layer)
    ox = SIDE_W * SCALE
    for r in range(1, 5):
        for c in range(1, 8):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_item_slot(img, ox + (7 + 3 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_item_slot(img, ox + (7 + 5 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def build_anime_guild(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(147, 197, 253),
                                      dialogue="길드원들과 함께 성장해요 ★", seed=4)
    for col in (0,2,3,4,6,8):
        draw_item_slot(img,(SIDE_W+7+18*col)*SCALE,17*SCALE)

    x0, y0, x1, y1 = slot_rect(1, 1, 3, 7, pad=-6)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(253, 216, 146, 115), width=2)
    img.alpha_composite(layer)
    ox = SIDE_W * SCALE
    for r in range(1, 4):
        for c in range(1, 8):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    draw_wide_button(img, 4, 0, 4, 2, icons["icon_wallet"], "금고 +1,000", "입금 & 공헌도", accent=(110, 231, 183), fill_rgb=(30, 54, 66))
    draw_wide_button(img, 4, 3, 4, 5, icons["icon_vault"], "금고 -1,000", "길드장 출금", accent=(253, 216, 146), fill_rgb=(54, 42, 70))
    draw_wide_button(img, 4, 6, 4, 8, icons["icon_summon"], "소환 요청창", "기사 수락/거절", accent=(125, 211, 252), fill_rgb=(34, 46, 82))

    for c0,c1,label in [(0,1,"뒤로"),(2,3,"초대"),(4,5,"관리"),(6,8,"금고")]:
        draw_wide_button(img,5,c0,5,c1,None,label,accent=(158,190,239),fill_rgb=(30,43,67))
    return img


def build_anime_team(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(103, 232, 249),
                                      dialogue="파티원들의 좌표를 한눈에 볼 수 있어요 ♪", seed=5)
    draw_wide_button(img, 0, 0, 0, 2, icons["icon_team"], "내 팀 현황", "최대 8명 · 자동위임", accent=(103, 232, 249), fill_rgb=(32, 50, 80))
    draw_wide_button(img, 0, 3, 0, 5, icons["icon_accept"], "새 팀 생성", "파티 즉시 개설", accent=(110, 231, 183), fill_rgb=(30, 54, 66))
    draw_wide_button(img, 0, 6, 0, 8, icons["icon_chat_team"], "팀 채팅 ON", "파티원 전용 채팅", accent=(103, 232, 249), fill_rgb=(32, 50, 80))

    x0, y0, x1, y1 = slot_rect(1, 1, 3, 7, pad=-10)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(103, 232, 249, 115), width=2)
    img.alpha_composite(layer)
    ox = SIDE_W * SCALE
    for r in [1, 3]:
        for c in [1, 3, 5, 7]:
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE, accent=(103, 232, 249))

    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_wide_button(img, 5, 3, 5, 5, icons["icon_decline"], "팀 탈퇴하기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def build_anime_teleport(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(196, 181, 253),
                                      dialogue="어디로 이동할까요? 안전하게 모실게요 ★", seed=6)
    draw_wide_button(img, 0, 0, 0, 2, icons["icon_accept"], "현재 위치 홈 저장", "원클릭 추가", accent=(110, 231, 183), fill_rgb=(30, 54, 66))
    draw_wide_button(img, 0, 3, 0, 5, icons["icon_accept"], "받은 TPA 확인", "수락 / 거절창", accent=(125, 211, 252), fill_rgb=(34, 46, 82))
    draw_wide_button(img, 0, 6, 0, 8, icons["icon_back"], "사망지 복귀", "/back 즉시 이동", accent=(216, 180, 254), fill_rgb=(48, 36, 80))

    ox = SIDE_W * SCALE
    for (c0, c1, acc) in [(0, 3, (253, 216, 146)), (5, 8, (125, 211, 252))]:
        x0, y0, x1, y1 = slot_rect(1, c0, 4, c1, pad=-4)
        layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(*acc, 115), width=2)
        img.alpha_composite(layer)
        for r in range(1, 5):
            for c in range(c0, c1 + 1):
                draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def build_anime_confirm(mascot, icons):
    img = create_anime_base_container(mascot, 3, accent_rgb=(244, 168, 212),
                                      dialogue="긴급 요청이 도착했어요! 수락하실래요?", seed=7)
    ox = SIDE_W * SCALE
    draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + 0 * 18) * SCALE, accent=(253, 224, 148))
    draw_wide_button(img, 1, 1, 1, 3, icons["icon_accept"], "수락하고 이동", "즉시 텔레포트 ★", accent=(110, 231, 183), fill_rgb=(28, 58, 56))
    draw_wide_button(img, 1, 5, 1, 7, icons["icon_decline"], "요청 거절", "창 닫기", accent=(251, 113, 133), fill_rgb=(68, 28, 48))

    d = ImageDraw.Draw(img)
    f = load_font(15, bold=False)
    msg = "※ 전투 중에는 안전을 위해 순간이동이 제한됩니다."
    bb = d.textbbox((0, 0), msg, font=f)
    d.text((ox + (MAIN_W * SCALE - (bb[2] - bb[0])) // 2, (17 + 2 * 18) * SCALE + 22), msg, font=f, fill=(224, 210, 244, 230))
    return img


def build_anime_settings(mascot,icons):
    img=create_anime_base_container(mascot,6,accent_rgb=(158,190,239),dialogue="아이콘에 마우스를 올려 자세한 내용을 확인하세요.",seed=8)
    for row,title,icon in [(1,"공격 대상 HP바","icon_rank"),(2,"거래소 알림","icon_auction"),(3,"사이드바 HUD","icon_settings")]:
        draw_wide_button(img,row,0,row,8,icons[icon],title,accent=(158,190,239),fill_rgb=(30,43,67))
    draw_wide_button(img,5,0,5,0,None,"뒤로",accent=(158,190,239),fill_rgb=(30,43,67))
    return img


def build_anime_friends(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(249, 168, 212),
                                      dialogue="소중한 친구들과 함께 모험해요 ♥", seed=9)
    draw_tab_pill(img, 0, 0, "현황", accent=(249, 168, 212))
    draw_tab_pill(img, 0, 2, "내 친구", accent=(253, 216, 146))
    draw_tab_pill(img, 0, 4, "받은요청", accent=(110, 231, 183))
    draw_tab_pill(img, 0, 6, "유저추가", accent=(125, 211, 252))
    draw_tab_pill(img, 0, 8, "도움말", accent=(216, 180, 254))

    x0, y0, x1, y1 = slot_rect(1, 1, 4, 7, pad=-6)
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle([x0, y0, x1, y1], radius=16, fill=(24, 20, 48, 150), outline=(249, 168, 212, 125), width=2)
    img.alpha_composite(layer)
    ox = SIDE_W * SCALE
    for r in range(1, 5):
        for c in range(1, 8):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_item_slot(img, ox + (7 + 3 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(249, 168, 212))
    draw_item_slot(img, ox + (7 + 5 * 18) * SCALE, (17 + 5 * 18) * SCALE)
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def build_anime_trade(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(249, 168, 212),
                                      dialogue="안전하게 서로 확인하고 교환하세요 ★", seed=10)
    ox = SIDE_W * SCALE

    # Top section header badges in Row 0 (aligned cleanly above Rows 1..3 panels)
    hdr_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    hd = ImageDraw.Draw(hdr_layer)
    f_hdr = load_font(18, bold=True)
    f_coin = load_font(15, bold=True)

    # Left header: "★ 내 교환품" (Rose-pink)
    lx0, ly0, lx1, ly1 = slot_rect(0, 0, 0, 3, pad=4)
    hd.rounded_rectangle([lx0, ly0 + 16, lx1, ly1 + 2], radius=12, fill=(76, 30, 58, 220), outline=(249, 168, 212, 230), width=2)
    t_left = "★ 내 교환품"
    bl = hd.textbbox((0, 0), t_left, font=f_hdr)
    hd.text((lx0 + (lx1 - lx0 - (bl[2] - bl[0])) // 2, ly0 + 26), t_left, font=f_hdr, fill=(255, 232, 244, 255))

    # Center header: "코인" (Gold)
    cx0, cy0, cx1, cy1 = slot_rect(0, 4, 0, 4, pad=4)
    hd.rounded_rectangle([cx0, cy0 + 16, cx1, cy1 + 2], radius=12, fill=(68, 52, 24, 225), outline=(253, 224, 148, 235), width=2)
    t_mid = "코인"
    bm = hd.textbbox((0, 0), t_mid, font=f_coin)
    hd.text((cx0 + (cx1 - cx0 - (bm[2] - bm[0])) // 2, cy0 + 28), t_mid, font=f_coin, fill=(254, 243, 199, 255))

    # Right header: "★ 상대 교환품" (Cyan)
    rx0, ry0, rx1, ry1 = slot_rect(0, 5, 0, 8, pad=4)
    hd.rounded_rectangle([rx0, ry0 + 16, rx1, ry1 + 2], radius=12, fill=(24, 58, 78, 220), outline=(103, 232, 249, 230), width=2)
    t_right = "★ 상대 교환품"
    br = hd.textbbox((0, 0), t_right, font=f_hdr)
    hd.text((rx0 + (rx1 - rx0 - (br[2] - br[0])) // 2, ry0 + 26), t_right, font=f_hdr, fill=(224, 248, 255, 255))
    img.alpha_composite(hdr_layer)

    # Left panel (Rows 1..3, Cols 0..3): Rose-pink accent border + 12 clean item slots
    x0, y0, x1, y1 = slot_rect(1, 0, 3, 3, pad=-1)
    p_left = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(p_left).rounded_rectangle([x0, y0, x1, y1], radius=14, fill=(44, 24, 48, 155), outline=(249, 168, 212, 210), width=2)
    img.alpha_composite(p_left)
    for r in range(1, 4):
        for c in range(0, 4):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    # Center column (Col 4, Rows 1..3): Gold coin adjustment slot accents (13, 22, 31)
    gx0, gy0, gx1, gy1 = slot_rect(1, 4, 3, 4, pad=0)
    p_mid = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(p_mid).rounded_rectangle([gx0, gy0, gx1, gy1], radius=12, fill=(48, 38, 26, 150), outline=(253, 224, 148, 175), width=2)
    img.alpha_composite(p_mid)
    for r in range(1, 4):
        draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + r * 18) * SCALE, accent=(253, 224, 148))

    # Right panel (Rows 1..3, Cols 5..8): Cyan accent border + 12 clean item slots
    x0, y0, x1, y1 = slot_rect(1, 5, 3, 8, pad=-1)
    p_right = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(p_right).rounded_rectangle([x0, y0, x1, y1], radius=14, fill=(22, 36, 56, 155), outline=(103, 232, 249, 210), width=2)
    img.alpha_composite(p_right)
    for r in range(1, 4):
        for c in range(5, 9):
            draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + r * 18) * SCALE)

    # Row 4 subtle safety reminder ribbon
    note_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    nd = ImageDraw.Draw(note_layer)
    nx0, ny0, nx1, ny1 = slot_rect(4, 0, 4, 8, pad=6)
    nd.rounded_rectangle([nx0, ny0 + 10, nx1, ny1 - 10], radius=12, fill=(28, 22, 54, 165), outline=(248, 206, 224, 110), width=2)
    f_note = load_font(14, bold=True)
    note_txt = "★ 양측 모두 확정 후 3초 카운트다운이 완료되면 안전하게 교환됩니다 ★"
    bn = nd.textbbox((0, 0), note_txt, font=f_note)
    nd.text((nx0 + (nx1 - nx0 - (bn[2] - bn[0])) // 2, ny0 + 21), note_txt, font=f_note, fill=(238, 226, 252, 235))
    img.alpha_composite(note_layer)

    # Row 5: Emerald confirm card (45..46), Cancel (47), Center countdown slot (49), Partner status (51..52)
    draw_wide_button(img, 5, 0, 5, 1, icons["icon_accept"], "확정", accent=(110, 231, 183), fill_rgb=(28, 58, 56))
    draw_item_slot(img, ox + (7 + 2 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(251, 113, 133))

    # Glowing center countdown slot (49 = r5, c4)
    glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    cdx0, cdy0, cdx1, cdy1 = slot_rect(5, 4, 5, 4, pad=-6)
    ImageDraw.Draw(glow).ellipse([cdx0, cdy0, cdx1, cdy1], fill=(253, 224, 148, 85))
    glow = glow.filter(ImageFilter.GaussianBlur(10))
    img.alpha_composite(glow)
    draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(253, 224, 148))

    # Partner status card (51..52 = r5, c6..7)
    draw_wide_button(img, 5, 6, 5, 7, icons["icon_friend"], "상대", accent=(103, 232, 249), fill_rgb=(26, 48, 72))
    return img


def build_anime_vault(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(216, 180, 254),
                                      dialogue="소중한 보물은 창고에 안전하게 보관해요 ★", seed=11)
    ox = SIDE_W * SCALE

    # Rows 0..4 (all 45 slots, cols 0..8): Airy lavender-glass storage grid with thin rose-gold frame
    x0, y0, x1, y1 = slot_rect(0, 0, 4, 8, pad=-2)
    y1 -= 2  # Crisp separation above Row 5 navigation tray
    grid_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    gd = ImageDraw.Draw(grid_layer)
    gd.rounded_rectangle([x0, y0, x1, y1], radius=14, fill=(38, 34, 72, 130), outline=(248, 206, 224, 195), width=2)
    img.alpha_composite(grid_layer)

    # Crisp airy lavender-glass slots for maximum item legibility
    slot_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    sd = ImageDraw.Draw(slot_layer)
    for r in range(5):
        for c in range(9):
            sx = ox + (7 + c * 18) * SCALE
            sy = (17 + r * 18) * SCALE
            sd.rounded_rectangle([sx + 3, sy + 3, sx + 68, sy + 68], radius=10,
                                 fill=(46, 42, 82, 165), outline=(232, 212, 250, 120), width=2)
    img.alpha_composite(slot_layer)

    # Row 5: Clean dark-glass navigation tray for Prev (45), Pages 1..5 (46..50), Hub (52), Save & Close (53)
    tx0, ty0, tx1, ty1 = slot_rect(5, 0, 5, 8, pad=-2)
    ty0 += 3  # Clean 3px gap below storage grid frame
    nav_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    nd = ImageDraw.Draw(nav_layer)
    nd.rounded_rectangle([tx0, ty0, tx1, ty1], radius=14, fill=(20, 16, 42, 210), outline=(216, 180, 254, 155), width=2)
    # Subtle divider in empty col 6 (slot 51)
    sep_x = ox + (7 + 6 * 18 + 9) * SCALE
    nd.line([(sep_x, ty0 + 12), (sep_x, ty1 - 12)], fill=(216, 180, 254, 110), width=2)
    img.alpha_composite(nav_layer)

    # Prev (45 = r5, c0)
    draw_item_slot(img, ox + (7 + 0 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(248, 198, 224))
    # Pages 1..5 (46..50 = r5, c1..5)
    for c in range(1, 6):
        draw_item_slot(img, ox + (7 + c * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(196, 181, 253))
    # Hub (52 = r5, c7)
    draw_item_slot(img, ox + (7 + 7 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(125, 211, 252))
    # Save & Close (53 = r5, c8)
    draw_item_slot(img, ox + (7 + 8 * 18) * SCALE, (17 + 5 * 18) * SCALE, accent=(251, 113, 133))
    return img


def build_anime_gacha(mascot, icons):
    img = create_anime_base_container(mascot, 6, accent_rgb=(249, 168, 212),
                                      dialogue="오늘의 행운을 시험해 볼까요? ★★", seed=12)
    ox = SIDE_W * SCALE
    mw = MAIN_W * SCALE

    # Dreamy extra starlight & sakura shimmer backdrop inside main panel
    shimmer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    shd = ImageDraw.Draw(shimmer)
    cx_panel = ox + mw // 2
    # Soft celestial aura behind center banner & pull row
    shd.ellipse([cx_panel - 230, 80, cx_panel + 230, 340], fill=(249, 168, 212, 52))
    shd.ellipse([cx_panel - 150, 120, cx_panel + 150, 300], fill=(253, 224, 148, 56))
    shd.ellipse([cx_panel - 240, 240, cx_panel + 240, 430], fill=(196, 181, 253, 46))
    shimmer = shimmer.filter(ImageFilter.GaussianBlur(34))
    img.alpha_composite(shimmer)

    # Extra starlight sparkles & floating sakura petals
    deco = Image.new("RGBA", img.size, (0, 0, 0, 0))
    dd = ImageDraw.Draw(deco)
    for sx, sy, sr, col in [
        (ox + 66, 98, 11, (255, 244, 206, 235)),
        (ox + 114, 148, 6, (255, 214, 238, 215)),
        (ox + mw - 68, 102, 12, (255, 244, 206, 235)),
        (ox + mw - 118, 152, 7, (196, 232, 255, 215)),
        (ox + 82, 260, 8, (255, 220, 242, 210)),
        (ox + mw - 84, 256, 9, (255, 240, 200, 220)),
        (ox + 70, 386, 7, (196, 232, 255, 200)),
        (ox + mw - 72, 384, 8, (255, 214, 238, 210)),
    ]:
        draw_sparkle(dd, sx, sy, sr, col)
    for px, py, psz, pang in [
        (ox + 95, 195, 10, 22), (ox + mw - 98, 192, 11, -30),
        (ox + 150, 258, 8, 50), (ox + mw - 148, 262, 9, -48),
        (ox + 120, 372, 9, 18), (ox + mw - 122, 370, 10, -24),
    ]:
        draw_sakura_petal(deco, px, py, psz, pang, alpha=130)

    # Row 0 decorative pickup title banner
    rx0, ry0, rx1, ry1 = slot_rect(0, 1, 0, 7, pad=6)
    dd.rounded_rectangle([rx0, ry0 + 8, rx1, ry1 - 8], radius=14, fill=(44, 28, 74, 205), outline=(253, 224, 148, 215), width=2)
    f_banner = load_font(20, bold=True)
    btxt = "★ 달빛 소원 · 스페셜 가챠 ★"
    bb = dd.textbbox((0, 0), btxt, font=f_banner)
    dd.text((rx0 + (rx1 - rx0 - (bb[2] - bb[0])) // 2, ry0 + 18), btxt, font=f_banner, fill=(255, 244, 214, 255))
    img.alpha_composite(deco)

    # Highlighted center banner area (Row 1, cols 3..5) for Gacha Banner / Pity / Drop Rates
    bx0, by0, bx1, by1 = slot_rect(1, 3, 1, 5, pad=-8)
    b_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    bd = ImageDraw.Draw(b_layer)
    bd.rounded_rectangle([bx0, by0, bx1, by1], radius=16, fill=(52, 32, 82, 215), outline=(253, 224, 148, 240), width=3)
    bd.rounded_rectangle([bx0 + 5, by0 + 5, bx1 - 5, by1 - 5], radius=12, outline=(249, 168, 212, 165), width=2)
    draw_sparkle(bd, bx0 + 12, by0 + 12, 7, (255, 248, 216, 245))
    draw_sparkle(bd, bx1 - 12, by0 + 12, 7, (255, 248, 216, 245))
    img.alpha_composite(b_layer)

    draw_item_slot(img, ox + (7 + 3 * 18) * SCALE, (17 + 1 * 18) * SCALE, accent=(249, 168, 212))
    draw_item_slot(img, ox + (7 + 4 * 18) * SCALE, (17 + 1 * 18) * SCALE, accent=(253, 224, 148))
    draw_item_slot(img, ox + (7 + 5 * 18) * SCALE, (17 + 1 * 18) * SCALE, accent=(125, 211, 252))

    # Crisp sub-labels directly beneath Row 1 banner in Row 2 space
    lbl_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ld = ImageDraw.Draw(lbl_layer)
    f_sub = load_font(12, bold=True)
    for col, txt, col_rgb in [
        (3, "확률표", (255, 214, 238, 245)),
        (4, "픽업 배너", (254, 240, 196, 255)),
        (5, "천장 현황", (196, 238, 255, 245)),
    ]:
        sx0, _, sx1, _ = slot_rect(1, col, 1, col, pad=0)
        tb = ld.textbbox((0, 0), txt, font=f_sub)
        ld.text((sx0 + (sx1 - sx0 - (tb[2] - tb[0])) // 2, by1 + 8), txt, font=f_sub, fill=col_rgb)
    img.alpha_composite(lbl_layer)

    # Row 3 featured glowing slots: 1x Pull (29=c2), Free Ticket (31=c4), 5x Pull (33=c6)
    pull_specs = [
        (2, (125, 211, 252), "1회 뽑기", (30, 52, 82, 225)),
        (4, (253, 224, 148), "★ 무료 티켓", (76, 46, 70, 235)),
        (6, (216, 180, 254), "5회 연속", (54, 34, 86, 225)),
    ]
    for col, acc, label, pill_bg in pull_specs:
        px0, py0, px1, py1 = slot_rect(3, col, 3, col, pad=-10)
        g_layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ImageDraw.Draw(g_layer).ellipse([px0 - 6, py0 - 6, px1 + 6, py1 + 6], fill=(*acc, 95))
        g_layer = g_layer.filter(ImageFilter.GaussianBlur(14))
        img.alpha_composite(g_layer)

        draw_item_slot(img, ox + (7 + col * 18) * SCALE, (17 + 3 * 18) * SCALE, accent=acc)

        # Label pill beneath each pull slot (in Row 4 area)
        pl = Image.new("RGBA", img.size, (0, 0, 0, 0))
        pd = ImageDraw.Draw(pl)
        lx0, _, lx1, _ = slot_rect(4, col, 4, col, pad=-10)
        ly0 = (17 + 4 * 18) * SCALE + 8
        ly1 = ly0 + 30
        pd.rounded_rectangle([lx0, ly0, lx1, ly1], radius=12, fill=pill_bg, outline=(*acc, 230), width=2)
        f_p = load_font(14, bold=True)
        tb = pd.textbbox((0, 0), label, font=f_p)
        pd.text((lx0 + (lx1 - lx0 - (tb[2] - tb[0])) // 2, ly0 + 6), label, font=f_p, fill=(255, 250, 255, 255))
        img.alpha_composite(pl)

    # Row 5: Wide Menu (0..1) & Close (7..8) buttons
    draw_wide_button(img, 5, 0, 5, 1, icons["icon_return"], "뒤로", accent=(125, 211, 252), fill_rgb=(34, 46, 80))
    draw_wide_button(img, 5, 7, 5, 8, icons["icon_close"], "닫기", accent=(251, 113, 133), fill_rgb=(68, 30, 52))
    return img


def luna_cards(mascot,icons,cards,seed):
    img=create_anime_base_container(mascot,6,accent_rgb=(158,190,239),dialogue="아이콘에 마우스를 올려 자세한 내용을 확인하세요.",seed=seed)
    for r0,c0,r1,c1,icon,label in cards:
        draw_wide_button(img,r0,c0,r1,c1,icons.get(icon),label,accent=(158,190,239),fill_rgb=(30,43,67),hero=r1>r0)
    return img

def build_luna_shop(mascot,icons):
    return luna_cards(mascot,icons,[(1,0,3,2,"icon_shop","일반"),(1,3,3,5,"icon_usershop","유저"),(1,6,3,8,"icon_auction","경매"),(4,0,4,8,"icon_wallet","거래"),(5,3,5,5,"icon_rank","루나 뽑기")],21)

def build_luna_rank(mascot,icons):
    return luna_cards(mascot,icons,[(0,0,1,4,"icon_guild","길드"),(0,5,1,8,"icon_summon","명성"),(2,0,3,4,"icon_rank","레벨"),(2,5,3,8,"icon_accept","출석")],22)

def build_luna_home(mascot,icons):
    cards=[]
    for i,(ico,label) in enumerate([("icon_rank","레벨·스킬"),("icon_accept","업적"),("icon_rank","칭호"),("icon_vault","개인 창고"),("icon_tpa","홈·이동"),("icon_friend","친구·팀"),("icon_rank","퀘스트"),("icon_summon","전투 기록"),("icon_wallet","송금")]):
        row=1+i//3;c=(i%3)*3;cards.append((row,c,row,c+2,ico,label))
    return luna_cards(mascot,icons,cards,23)


def build_hp_segment(kind: str) -> Image.Image:
    """Crisp 4x HD RPG HP bar segment (full / half / empty / left cap / right cap)."""
    if kind in ("left", "right"):
        im = Image.new("RGBA", (12, 32), (0, 0, 0, 0))
        d = ImageDraw.Draw(im)
        if kind == "left":
            d.rounded_rectangle([2, 6, 14, 26], radius=6, fill=(24, 20, 44, 235), outline=(248, 206, 224, 240), width=2)
        else:
            d.rounded_rectangle([-2, 6, 10, 26], radius=6, fill=(24, 20, 44, 235), outline=(248, 206, 224, 240), width=2)
        return im

    im = Image.new("RGBA", (22, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # Dark glass cell backing
    d.rectangle([0, 6, 21, 26], fill=(24, 20, 44, 230))
    d.line([(0, 6), (21, 6)], fill=(248, 206, 224, 220), width=2)
    d.line([(0, 26), (21, 26)], fill=(248, 206, 224, 220), width=2)
    # Inner segment bar
    if kind == "full":
        d.rounded_rectangle([2, 9, 19, 23], radius=3, fill=(244, 63, 94, 255))
        d.rectangle([3, 10, 18, 13], fill=(253, 164, 175, 255))  # Top glossy highlight
    elif kind == "half":
        d.rounded_rectangle([2, 9, 10, 23], radius=2, fill=(244, 63, 94, 255))
        d.rectangle([3, 10, 9, 13], fill=(253, 164, 175, 255))
        d.rectangle([11, 9, 19, 23], fill=(42, 36, 68, 220))
    else:
        d.rounded_rectangle([2, 9, 19, 23], radius=3, fill=(42, 36, 68, 220))
    return im


def build_team_beacon_glyph() -> Image.Image:
    """Glowing cyan-mint anime diamond beacon icon for teammate overhead waypoint."""
    im = Image.new("RGBA", (40, 40), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    # Outer glow diamond
    d.polygon([(20, 2), (38, 20), (20, 38), (2, 20)], fill=(103, 232, 249, 110))
    # Main crystal diamond
    d.polygon([(20, 5), (34, 20), (20, 35), (6, 20)], fill=(34, 211, 238, 255), outline=(240, 253, 255, 255))
    # Inner bright facet
    d.polygon([(20, 10), (27, 20), (20, 30), (13, 20)], fill=(207, 250, 254, 255))
    return im


def build_hd_pill_badge(text: str, bg_rgba, border_rgba, text_rgba) -> Image.Image:
    f = load_font(22, bold=True)
    tmp = Image.new("RGBA", (200, 44), (0, 0, 0, 0))
    bb = ImageDraw.Draw(tmp).textbbox((0, 0), text, font=f)
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    w, h = tw + 26, 36
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([1, 1, w - 2, h - 2], radius=12, fill=bg_rgba, outline=border_rgba, width=2)
    d.text(((w - tw) // 2, (h - th) // 2 - 3), text, font=f, fill=text_rgba)
    return im


GRID = [r*9+c for r in range(1,5) for c in range(1,8)]
FOOT = [(5,0,5,1,"뒤로"),(5,7,5,8,"닫기")]
def tabs(*names):
    return [(0,1+i*2,0,2+i*2,n) for i,n in enumerate(names)]
def confirm(label, row=3):
    return ([13,45], [(row,2,4,6,label)])
def amount(label):
    return ([4,19,21,22,23,25,31,45],[(1,1,1,3,"구매"),(1,5,1,7,"판매"),(4,2,4,6,label)])
# Stable private-use glyph blocks. Each panel occupies at most 16 tiles.
PANELS = {
    "list": (list(range(46)), []),
    "inventory": (list(range(36))+[45], []),
    "checkin": (list(range(10,17))+[45], [(3,2,4,6,"오늘 출석하기")]),
    "checked": (list(range(10,17))+[45], [(3,2,4,6,"오늘 출석 완료")]),
    "transfer": confirm("송금 확정"),
    "combat": (GRID+[4,45], []),
    "goods": (GRID+list(range(6))+[8,45,49,53], [(0,6,0,7,"검색")]),
    "buy": amount("구매 확정"),
    "sell": amount("판매 확정"),
    "listings": (GRID+[0,45,46,49,53], tabs("검색","정렬","내 매물","등록")),
    "duration": ([45],[(1,1,2,3,"1시간"),(1,5,2,7,"6시간"),(3,1,4,3,"24시간"),(3,5,4,7,"48시간")]),
    "register": confirm("판매 등록 확정"),
    "cancel": confirm("매물 취소",4),
    "bid": confirm("입찰하기",4),
    "purchase": confirm("구매 확정",4),
    "mail_send": confirm("보내기"),
    "directory": (GRID+[0,4,8,45,53], []),
    "storage": (list(range(48))+[49,53], []),
    "manage": ([11,13,15,45], [(3,2,3,6,"길드 탈퇴")]),
    "leaderboard": ([19,22,25,45,46,47,49,51,53]+[r*9+c for r in (3,4) for c in range(1,8)], tabs("길드","명성","레벨","출석")),
    "quests": ([28,30,32,34], FOOT),
    "draw": confirm("뽑기 확정"),
    "bounties": (GRID+[0,8], []),
    "skills": ([0,4,8,19,21,23,25], FOOT),
    "admin": (GRID+list(range(9)), FOOT),
    "user": ([0,10,12,14,16,28,30,32,34,40], FOOT),
    "editor": ([4]+list(range(9,17))+list(range(18,24))+[26], []),
    "achievements": (GRID+[0,4,48,50], FOOT),
    "titles": (GRID+[4], FOOT),
    "buffs": ([0,4,20,22,24], FOOT),
    "leave": ([45],[(2,2,3,6,"탈퇴 확정")]),
}
def panel_art(mascot, key):
    slots, buttons = PANELS[key]
    rows = 3 if key == "editor" else 6
    img = create_anime_base_container(mascot,rows,accent_rgb=(158,190,239),dialogue="아이콘 위에 마우스를 올려 보세요.",seed=35)
    used = set()
    for slot in slots:
        assert slot not in used and 0 <= slot < rows*9
        used.add(slot)
        r,c = divmod(slot,9)
        accent = {19:(194,215,235),22:(247,213,133),25:(218,154,113)}.get(slot) if key=="leaderboard" else None
        draw_item_slot(img,(SIDE_W+7+c*18)*SCALE,(17+r*18)*SCALE,accent=accent)
    if key=="leaderboard":
        # Clearly labeled podium above the item slots, with a gold first-place card.
        for c,label,accent in [(0,"2위",(194,215,235)),(3,"1위",(247,213,133)),(6,"3위",(218,154,113))]:
            draw_wide_button(img,1,c,1,c+2,None,label,accent=accent,fill_rgb=(20,31,50))
        # Footer navigation and larger lower-rank grid align with the Java slots.
        # No dynamic names are baked into the pack; names/values come from live item tooltips.

    for r,c,end,col,label in buttons:
        for y in range(r,end+1):
            for x in range(c,col+1):
                assert y*9+x not in used and 0<=x<9 and 0<=y<rows
                used.add(y*9+x)
        accent = (251,151,173) if label in ("탈퇴 확정","길드 탈퇴","매물 취소","판매","판매 확정") else (158,207,245)
        draw_wide_button(img,r,c,end,col,None,label,accent=accent,fill_rgb=(30,43,67))
    return img

def build_hd_resource_pack():
    assets = stage_ai_assets()
    mascot = extract_mascot(assets["mascot_luna.jpg"])
    icons = extract_ai_icons(assets["icons_sheet_1.jpg"], assets["icons_sheet_2.jpg"], assets["icons_achievements.jpg"])

    if RP_DIR.exists():
        shutil.rmtree(RP_DIR)

    tex_gui = RP_DIR / "assets" / "dalmarket" / "textures" / "gui"
    tex_item = RP_DIR / "assets" / "dalmarket" / "textures" / "item" / "ui"
    tex_badge = RP_DIR / "assets" / "dalmarket" / "textures" / "font"
    models_item = RP_DIR / "assets" / "dalmarket" / "models" / "item" / "ui"
    items_def = RP_DIR / "assets" / "dalmarket" / "items" / "ui"
    font_dir = RP_DIR / "assets" / "dalmarket" / "font"
    for p in [tex_gui, tex_item, tex_badge, models_item, items_def, font_dir]:
        ensure_dir(p)

    pack_meta = {
        "pack": {
            "pack_format": 97,
            "min_format": [97, 0],
            "max_format": [97, 1],
            "description": "§d✦ 달빛상회 (DalMarket 6.0.3 Anime HD) §f루나 마스코트 · 서브컬처 UI §8[MC 26.3]",
        }
    }
    (RP_DIR / "pack.mcmeta").write_text(json.dumps(pack_meta, ensure_ascii=False, indent=2), encoding="utf-8")

    gui_specs = [
        *[("gui_"+key,0xE600+i*16,3 if key=="editor" else 6,lambda m,ic,k=key: panel_art(m,k))
          for i,key in enumerate(PANELS)],
        ("gui_guild_member",0xE500,6,lambda m,ic: luna_cards(m,ic,[(1, 0, 3, 4, 'icon_guild', '길드'), (1, 5, 3, 8, 'icon_vault', '금고'), (4, 0, 4, 8, 'icon_summon', '현상수배')],30)),
        ("gui_guild_guest",0xE510,6,lambda m,ic: luna_cards(m,ic,[(1, 0, 3, 8, 'icon_guild', '길드 가입'), (4, 0, 4, 8, 'icon_summon', '현상수배')],31)),
        ("gui_guild_safe",0xE520,6,lambda m,ic: luna_cards(m,ic,[(1, 0, 4, 4, 'icon_wallet', '공동 자금'), (1, 5, 4, 8, 'icon_vault', '공동 창고')],32)),
        ("gui_mail_hub",0xE530,6,lambda m,ic: luna_cards(m,ic,[(1, 0, 4, 4, 'icon_mail', '서버 우편'), (1, 5, 4, 8, 'icon_friend', '개인 우편')],33)),
        ("gui_social_hub",0xE540,6,lambda m,ic: luna_cards(m,ic,[(1, 0, 3, 4, 'icon_friend', '친구'), (1, 5, 3, 8, 'icon_team', '팀')],34)),
        ("gui_details",0xE550,6,lambda m,ic: luna_cards(m,ic,[(5, 0, 5, 1, 'icon_return', '뒤로'), (5, 7, 5, 8, 'icon_close', '닫기')],35)),
        ("gui_guild_money",0xE560,6,lambda m,ic: luna_cards(m,ic,[(3, 1, 4, 3, 'icon_wallet', '입금'), (3, 5, 4, 7, 'icon_vault', '길드장 출금')],36)),
        ("gui_hub", 0xE300, 6, build_anime_hub),
        ("gui_shop", 0xE310, 6, build_anime_shop),
        ("gui_market", 0xE320, 6, build_anime_market),
        ("gui_guild", 0xE330, 6, build_anime_guild),
        ("gui_team", 0xE340, 6, build_anime_team),
        ("gui_teleport", 0xE350, 6, build_anime_teleport),
        ("gui_confirm", 0xE360, 3, build_anime_confirm),
        ("gui_settings", 0xE370, 6, build_anime_settings),
        ("gui_friends", 0xE380, 6, build_anime_friends),
        ("gui_trade", 0xE390, 6, build_anime_trade),
        ("gui_vault", 0xE3A0, 6, build_anime_vault),
        ("gui_gacha", 0xE3B0, 6, build_anime_gacha),
        ("gui_luna_shop",0xE3C0,6,build_luna_shop),
        ("gui_luna_rank",0xE3D0,6,build_luna_rank),
        ("gui_luna_home",0xE3E0,6,build_luna_home),
    ]

    font_providers = [{
        "type": "space",
        "advances": {
            "\uF801": -1, "\uF802": -2, "\uF804": -4, "\uF808": -8,
            "\uF809": -16, "\uF80A": -32, "\uF80B": -64, "\uF80C": -128,
            "\uF821": 1, "\uF822": 2, "\uF824": 4, "\uF828": 8,
        },
    }]

    # Minecraft FontTexture.SIZE = 256 (max glyph <= 255x255).
    # Slice each 256x222 (or 256x168) screen at 3x Retina HD (768x666 / 768x504) into 4 columns (64pt = 192px)
    # x 4 rows (56, 56, 55, 55 pt = 168, 168, 165, 165 px) or 3 rows (56, 56, 56 pt = 168px).
    # Every tile is <= 192x168 px (< 255px) and gets alpha=1 corner anchors so Minecraft keeps exact 64pt advance!
    TILE_SCALE = 3
    gui_images = {}
    shared_tiles = {}
    for name, base_cp, chest_rows, builder in gui_specs:
        im = builder(mascot, icons)
        gui_images[name] = im
        logical_h = 222 if chest_rows == 6 else 168
        row_heights = [56, 56, 55, 55] if chest_rows == 6 else [56, 56, 56]
        scaled = im.resize((TOTAL_W * TILE_SCALE, logical_h * TILE_SCALE), Image.Resampling.LANCZOS)

        y_pt = 0
        tile_idx = 0
        for r_idx, rh_pt in enumerate(row_heights):
            ascent = 13 - y_pt
            y0_px = y_pt * TILE_SCALE
            y1_px = (y_pt + rh_pt) * TILE_SCALE
            for c_idx in range(4):
                x0_px = (c_idx * 64) * TILE_SCALE
                x1_px = ((c_idx + 1) * 64) * TILE_SCALE
                tile = scaled.crop((x0_px, y0_px, x1_px, y1_px)).convert("RGBA")
                # Set invisible alpha=1 anchors at left & right edges so Minecraft never trims width
                tw, th = tile.size
                if tile.getpixel((0, 0))[3] == 0:
                    tile.putpixel((0, 0), (0, 0, 0, 1))
                if tile.getpixel((tw - 1, th - 1))[3] == 0:
                    tile.putpixel((tw - 1, th - 1), (0, 0, 0, 1))

                tile_name = f"{name}_r{r_idx}c{c_idx}.png"
                if name[4:] in PANELS:
                    digest = hashlib.sha256(tile.tobytes()).digest()
                    tile_name = shared_tiles.setdefault(digest, tile_name)
                if not (tex_gui / tile_name).exists():
                    tile.save(tex_gui / tile_name)
                font_providers.append({
                    "type": "bitmap",
                    "file": f"dalmarket:gui/{tile_name}",
                    "ascent": ascent,
                    "height": rh_pt,
                    "chars": [chr(base_cp + tile_idx)],
                })
                tile_idx += 1
            y_pt += rh_pt

    badges = [
        ("badge_admin", "\uE200", 9, 8, build_hd_pill_badge("ADMIN", (157, 23, 77, 235), (249, 168, 212, 255), (255, 241, 248, 255))),
        ("badge_master", "\uE201", 9, 8, build_hd_pill_badge("길드장", (120, 53, 15, 235), (253, 224, 148, 255), (254, 249, 195, 255))),
        ("badge_knight", "\uE202", 9, 8, build_hd_pill_badge("길드기사", (49, 46, 129, 235), (165, 180, 252, 255), (224, 231, 255, 255))),
        ("badge_all", "\uE203", 9, 8, build_hd_pill_badge("전체", (46, 38, 78, 230), (216, 180, 254, 220), (245, 243, 255, 255))),
        ("badge_guild", "\uE204", 9, 8, build_hd_pill_badge("길드", (102, 62, 28, 235), (253, 216, 146, 245), (254, 243, 199, 255))),
        ("badge_team", "\uE205", 9, 8, build_hd_pill_badge("팀", (22, 78, 99, 235), (103, 232, 249, 245), (207, 250, 254, 255))),
        ("glyph_coin", "\uE206", 9, 8, icons["icon_wallet"].resize((36, 36), Image.Resampling.LANCZOS)),
        ("glyph_heart", "\uE207", 9, 8, icons["icon_friend"].resize((36, 36), Image.Resampling.LANCZOS)),
        ("hp_seg_full", "\uE210", 8, 7, build_hp_segment("full")),
        ("hp_seg_half", "\uE211", 8, 7, build_hp_segment("half")),
        ("hp_seg_empty", "\uE212", 8, 7, build_hp_segment("empty")),
        ("hp_cap_left", "\uE213", 8, 7, build_hp_segment("left")),
        ("hp_cap_right", "\uE214", 8, 7, build_hp_segment("right")),
        ("team_beacon", "\uE215", 10, 8, build_team_beacon_glyph()),
    ]
    for name, char, height, ascent, im in badges:
        im.save(tex_badge / f"{name}.png")
        font_providers.append({
            "type": "bitmap",
            "file": f"dalmarket:font/{name}.png",
            "ascent": ascent,
            "height": height,
            "chars": [char],
        })

    (font_dir / "ui.json").write_text(json.dumps({"providers": font_providers}, ensure_ascii=False, indent=2), encoding="utf-8")

    for name, im in icons.items():
        im.save(tex_item / f"{name}.png")
        (models_item / f"{name}.json").write_text(
            json.dumps({"parent": "minecraft:item/generated", "textures": {"layer0": f"dalmarket:item/ui/{name}"}}, indent=2),
            encoding="utf-8",
        )
        (items_def / f"{name}.json").write_text(
            json.dumps({"model": {"type": "minecraft:model", "model": f"dalmarket:item/ui/{name}"}}, indent=2),
            encoding="utf-8",
        )

    # Keep the animated heart model from the bundled pack, including its animation metadata.
    with zipfile.ZipFile(AI_DIR / "AngelHeart-26.3.zip") as hearts:
        (items_def / "ach_angel_heart_max.json").write_bytes(hearts.read("assets/angel/items/heart_2d.json"))
        import io
        atlas = Image.open(io.BytesIO(hearts.read("assets/angel/textures/item/heart_2d.png"))).convert("RGBA")
        icons["ach_angel_heart_max"] = atlas.crop((0,0,atlas.width,atlas.width))
    # Merge AngelHeart-26.3.zip (assets/angel/**) into unified server resource pack
    angel_zip = AI_DIR / "AngelHeart-26.3.zip"
    if angel_zip.exists():
        with zipfile.ZipFile(angel_zip, "r") as az:
            for info in az.infolist():
                if info.is_dir() or not info.filename.startswith("assets/angel/"):
                    continue
                target = RP_DIR / info.filename
                ensure_dir(target.parent)
                target.write_bytes(az.read(info.filename))

    ensure_dir(OUT_ZIP.parent)
    with zipfile.ZipFile(OUT_ZIP, "w", zipfile.ZIP_DEFLATED) as zf:
        for file_path in sorted(RP_DIR.rglob("*")):
            if file_path.is_file():
                info = zipfile.ZipInfo(file_path.relative_to(RP_DIR).as_posix(), (2026,1,1,0,0,0))
                zf.writestr(info,file_path.read_bytes(),compress_type=zipfile.ZIP_DEFLATED)

    sha1 = hashlib.sha1(OUT_ZIP.read_bytes()).hexdigest()
    (OUT_ZIP.parent / "DalMarket-ResourcePack-26.3.sha1.txt").write_text(sha1 + "\n", encoding="utf-8")

    render_anime_previews(gui_images, icons)
    print(f"Anime HD Resource pack built: {OUT_ZIP}")
    print(f"SHA-1: {sha1}")


def compose_anime_preview(base_gui: Image.Image, title: str, slot_items: dict[int, Image.Image], out_path: Path):
    canvas = base_gui.copy()
    ox = SIDE_W * SCALE
    icon_px = 16 * SCALE
    for slot_idx, icon in slot_items.items():
        r, c = divmod(slot_idx, 9)
        x = ox + (8 + c * 18) * SCALE
        y = (18 + r * 18) * SCALE
        if r == 0 and any(k in title for k in ("변동시세", "거래소", "달빛 길드", "친구 관리")):
            resized = icon.resize((44, 44), Image.Resampling.LANCZOS)
            canvas.alpha_composite(resized, (x + 10, y))
        else:
            resized = icon.resize((icon_px, icon_px), Image.Resampling.LANCZOS)
            canvas.alpha_composite(resized, (x, y))

    pad = 28
    frame = Image.new("RGBA", (canvas.width + pad * 2, canvas.height + pad * 2), (14, 12, 28, 255))
    frame.alpha_composite(canvas, (pad, pad))
    d = ImageDraw.Draw(frame)
    font = load_font(24, bold=True)
    tx, ty = pad + ox + 14 * SCALE, pad + 5 * SCALE + 1
    d.text((tx + 2, ty + 2), title, font=font, fill=(22, 12, 36, 225))
    d.text((tx, ty), title, font=font, fill=(255, 238, 248, 255))
    frame.save(out_path)


def render_anime_previews(gui_images, icons):
    ensure_dir(PREVIEW_DIR)
    try:
        ensure_dir(ARTIFACT_PREVIEW_DIR)
        copy_to_artifact = True
    except PermissionError:
        copy_to_artifact = False

    specs = [
        *[("preview_"+k+".png","gui_"+k,"루나",{}) for k in PANELS],
        ("preview_guild_member.png","gui_guild_member","길드",{}),
        ("preview_guild_guest.png","gui_guild_guest","길드",{}),
        ("preview_guild_safe.png","gui_guild_safe","길드 금고",{}),
        ("preview_mail_hub.png","gui_mail_hub","우편함",{}),
        ("preview_social_hub.png","gui_social_hub","친구·팀",{}),
        ("preview_details.png","gui_details","업적",{10:icons["ach_angel_heart_max"]}),
        ("preview_guild_money.png","gui_guild_money","공동 자금",{}),
        ("preview_hub.png", "gui_hub", "루나 야생", {}),
        ("preview_luna_shop.png","gui_luna_shop","달빛상회",{}),
        ("preview_luna_rank.png","gui_luna_rank","명예의 전당",{}),
        ("preview_luna_home.png","gui_luna_home","마이홈",{}),
        ("preview_shop.png", "gui_shop", "★ 변동시세 상점 · 광물", {
            0: icons["icon_wallet"], 2: icons["icon_shop"], 3: icons["icon_usershop"],
            4: icons["icon_home"], 5: icons["icon_summon"], 6: icons["icon_rank"], 8: icons["icon_trend_up"],
            10: icons["icon_trend_up"], 11: icons["icon_trend_down"], 12: icons["icon_trend_flat"],
            13: icons["icon_wallet"], 14: icons["icon_vault"],
            48: icons["icon_prev"], 49: icons["icon_wallet"], 50: icons["icon_next"],
        }),
        ("preview_market.png", "gui_market", "★ 거래소 · 경매장", {
            0: icons["icon_wallet"], 2: icons["icon_auction"], 3: icons["icon_usershop"],
            5: icons["icon_shop"], 6: icons["icon_mail"], 8: icons["icon_settings"],
            10: icons["icon_summon"], 11: icons["icon_rank"], 12: icons["icon_guild"], 13: icons["icon_vault"],
            48: icons["icon_prev"], 50: icons["icon_next"],
        }),
        ("preview_guild.png", "gui_guild", "★ 달빛 길드 · Lv.5", {
            0: icons["icon_guild"], 2: icons["icon_rank"], 4: icons["icon_vault"],
            6: icons["icon_summon"], 8: icons["icon_chat_guild"],
            10: icons["icon_rank"], 11: icons["icon_summon"], 12: icons["icon_guild"],
        }),
        ("preview_confirm.png", "gui_confirm", "★ 길드기사 소환 요청", {
            4: icons["icon_summon"],
        }),
        ("preview_friends.png", "gui_friends", "★ 친구 관리 · 내 친구", {
            0: icons["icon_friend"], 2: icons["icon_friend"], 4: icons["icon_mail"],
            6: icons["icon_accept"], 8: icons["icon_settings"],
            10: icons["icon_friend"], 11: icons["icon_friend"], 12: icons["icon_friend"],
            48: icons["icon_prev"], 49: icons["icon_friend"], 50: icons["icon_next"],
        }),
        ("preview_team.png", "gui_team", "★ 팀 (파티) · 좌표 공유", {
            10: icons["icon_rank"], 12: icons["icon_team"], 14: icons["icon_team"], 16: icons["icon_team"],
        }),
        ("preview_teleport.png", "gui_teleport", "★ 홈 & TPA 빠른 이동", {
            9: icons["icon_home"], 10: icons["icon_home"], 11: icons["icon_home"],
            14: icons["icon_tpa"], 15: icons["icon_tpa"], 16: icons["icon_tpa"],
        }),
        ("preview_settings.png", "gui_settings", "★ 채팅 채널 & 개인 설정", {
            28: icons["icon_toggle_on"], 31: icons["icon_toggle_on"], 34: icons["icon_toggle_off"],
        }),
        ("preview_trade.png", "gui_trade", "★ 1:1 안전 직거래", {
            9: icons["icon_shop"], 10: icons["icon_vault"], 18: icons["icon_rank"],
            13: icons["icon_wallet"], 22: icons["icon_wallet"], 31: icons["icon_wallet"],
            14: icons["icon_auction"], 15: icons["icon_mail"],
            47: icons["icon_decline"], 49: icons["icon_summon"],
        }),
        ("preview_vault.png", "gui_vault", "★ 개인 클라우드 창고 · 1P", {
            0: icons["icon_vault"], 1: icons["icon_shop"], 2: icons["icon_rank"],
            9: icons["icon_wallet"], 10: icons["icon_auction"],
            45: icons["icon_prev"], 46: icons["icon_vault"], 47: icons["icon_vault"],
            48: icons["icon_vault"], 49: icons["icon_vault"], 50: icons["icon_vault"],
            52: icons["icon_return"], 53: icons["icon_close"],
        }),
        ("preview_gacha.png", "gui_gacha", "★ 달빛 가챠 · 스페셜 소환", {
            12: icons["icon_settings"], 13: icons["icon_rank"], 14: icons["icon_wallet"],
            29: icons["icon_summon"], 31: icons["icon_mail"], 33: icons["icon_auction"],
        }),
    ]
    for fname, gui_key, title, items in specs:
        out_p = PREVIEW_DIR / fname
        compose_anime_preview(gui_images[gui_key], title, items, out_p)
        if copy_to_artifact:
            try:
                shutil.copy2(out_p, ARTIFACT_PREVIEW_DIR / fname)
            except PermissionError:
                pass


if __name__ == "__main__":
    build_hd_resource_pack()

