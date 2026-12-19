#!/usr/bin/env python3
"""Generate a 2x (512x512) companion Chinese UI resource pack from a locally cached
Origin Realms server resource pack.

No server textures are stored in this repository. Run this script locally against
your own cached download to produce dist/lingua-originrealms-ui-zh.zip.
"""

from __future__ import annotations

import argparse
import io
import json
import os
import struct
import sys
import zipfile
import zlib
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError as exc:
    sys.stderr.write("Missing Pillow. Install with: pip install pillow\n")
    raise SystemExit(1) from exc

RGBA = Tuple[int, int, int, int]
Box = Tuple[int, int, int, int]  # inclusive (x0, y0, x1, y1)

ORIGIN_REALMS_PACK_UUID = "4f9e0202-34f9-34a9-b1d4-fd0155735179"
DEFAULT_MC_DIR = Path(r"D:\klpqdq\.minecraft")
DEFAULT_GAME_DIR = DEFAULT_MC_DIR / "versions" / "fabric-loader-0.20.1-26.4" / "game"
DEFAULT_OUTPUT = Path(__file__).resolve().parent.parent / "dist" / "lingua-originrealms-ui-zh.zip"
DEFAULT_ICON_SRC = Path(__file__).resolve().parent.parent / "docs" / "brand" / "icon-512.png"

PACK_MCMETA = {
    "pack": {
        "description": "§aLingua Franca §7· 起源领域 UI 汉化\n§82x 高清界面贴图 (v0.0.6-beta)",
        "min_format": [75, 0],
        "max_format": [199, 99],
    }
}


def build_pack_icon_bytes(src_path: Path) -> Optional[bytes]:
    """Build a crisp 256x256 resource-pack pack.png derived from the mod's villager icon."""
    if not src_path.is_file():
        return None
    base = Image.open(src_path).convert("RGBA").resize((256, 256), resample=Image.Resampling.LANCZOS)
    overlay = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)
    # Subtle inner border matching the villager-globe green accent
    draw.rectangle((0, 0, 255, 255), outline=(46, 125, 50, 230), width=6)
    draw.rectangle((6, 6, 249, 249), outline=(174, 234, 0, 150), width=2)
    # Bottom-left sleek dark badge pill: "UI 2x" (keeps villager face and globe/文/A fully unobstructed)
    pill = (14, 198, 124, 240)
    draw.rounded_rectangle((pill[0] + 2, pill[1] + 3, pill[2] + 2, pill[3] + 3), radius=10, fill=(0, 0, 0, 150))
    draw.rounded_rectangle(pill, radius=10, fill=(24, 34, 28, 235), outline=(129, 212, 74, 240), width=3)
    label = "UI 2x"
    font = None
    for cand in (
        r"C:\Windows\Fonts\segoeuib.ttf",
        r"C:\Windows\Fonts\arialbd.ttf",
        r"C:\Windows\Fonts\msyhbd.ttc",
    ):
        if Path(cand).is_file():
            try:
                font = ImageFont.truetype(cand, 25)
                break
            except Exception:
                pass
    if font is None:
        font = ImageFont.load_default()
    bx0, by0, bx1, by1 = draw.textbbox((0, 0), label, font=font)
    tw, th = bx1 - bx0, by1 - by0
    tx = (pill[0] + pill[2] - tw) // 2 - bx0
    ty = (pill[1] + pill[3] - th) // 2 - by0
    draw.text((tx + 1, ty + 2), label, font=font, fill=(0, 0, 0, 190))
    draw.text((tx, ty), label, font=font, fill=(232, 255, 214, 255))
    merged = Image.alpha_composite(base, overlay)
    buf = io.BytesIO()
    merged.save(buf, format="PNG", optimize=True)
    return buf.getvalue()

# Origin Realms only ships en_* lang files (setting container.inventory to " ", etc.).
# Mirror the layout-hiding keys and toast headers for zh_cn so vanilla "物品栏" / "交易" /
# "已达成进度！" do not overlap custom menus on Chinese clients.
ZH_CN_LANG: Dict[str, str] = {
    "container.inventory": " ",
    "merchant.trades": " ",
    "advancements.toast.task": "",
    "advancements.toast.challenge": "§e徽章已完成！",
    "advancements.toast.goal": "§e徽章进度！",
    "gui.advancements": "个人资料",
    "key.advancements": "个人资料菜单",
    "biome.originrealms.aether": "天境",
    "biome.originrealms.aether_meadows": "天境草甸",
    "biome.originrealms.aether_overgrowth": "天境密林",
    "biome.originrealms.aether_springs": "天境泉谷",
    "biome.originrealms.autumn_forest": "秋日森林",
    "biome.originrealms.badlands_oasis": "恶地绿洲",
    "biome.originrealms.badlands_river": "恶地河流",
    "biome.originrealms.bandit_dungeon": "幽灵尖塔",
    "biome.originrealms.blighted_badlands": "枯疫恶地",
    "biome.originrealms.cold_autumn_forest": "寒带秋林",
    "biome.originrealms.cold_birch_forest": "寒带桦木林",
    "biome.originrealms.cold_maple_forest": "寒带枫树林",
    "biome.originrealms.depths": "深渊",
    "biome.originrealms.desert_river": "沙漠河流",
    "biome.originrealms.foothills": "山麓丘陵",
    "biome.originrealms.frosted_taiga": "霜雪针叶林",
    "biome.originrealms.glen": "幽谷",
    "biome.originrealms.ice_caves": "冰洞",
    "biome.originrealms.jungle_island": "丛林岛",
    "biome.originrealms.jungle_oasis": "丛林绿洲",
    "biome.originrealms.maple_forest": "枫树林",
    "biome.originrealms.mountain_valley": "山谷",
    "biome.originrealms.oasis": "绿洲",
    "biome.originrealms.old_growth_forest": "原始森林",
    "biome.originrealms.scoria_caves": "熔渣洞穴",
    "biome.originrealms.spawn_cemetery": "掘墓人墓地",
    "biome.originrealms.spawn_forest": "老獾森林",
    "biome.originrealms.spawn_indoors": "起源群岛",
    "biome.originrealms.spawn_outdoors": "起源群岛",
    "biome.originrealms.underground": "盆地",
    "subtitles.originrealms.boss_music.bandit_intro": " ",
    "subtitles.originrealms.boss_music.music_1": " ",
    "subtitles.originrealms.boss_music.music_2": " ",
    "subtitles.originrealms.boss_music.music_transition": " ",
    "subtitles.originrealms.entity.santa_arthur.laugh": "圣诞老人亚瑟：笑声",
}

# Common Origin Realms UI palette colors
WHITE: RGBA = (255, 255, 255, 255)
BLACK: RGBA = (0, 0, 0, 255)
TOPBAR_BG: RGBA = (78, 78, 78, 255)
TOPBAR_TEXT_GRAY: RGBA = (225, 225, 225, 255)
TOPBAR_SHADOW_DARK: RGBA = (39, 39, 39, 255)
BG_LIGHT: RGBA = (198, 198, 198, 255)
BG_LIGHT_199: RGBA = (199, 199, 199, 255)
BG_MID_166: RGBA = (166, 166, 166, 255)
TEXT_DARK: RGBA = (63, 63, 63, 255)
TEXT_DARK_62: RGBA = (62, 62, 62, 255)
TEXT_DARK_85: RGBA = (85, 85, 85, 255)
TEXT_DARK_88: RGBA = (88, 88, 90, 255)
TEXT_DARK_96: RGBA = (96, 96, 96, 255)
TEXT_GRAY_139: RGBA = (139, 139, 139, 255)
LINE_BADGE: RGBA = (38, 38, 38, 255)
BTN_ACTIVE: RGBA = (148, 148, 148, 255)
BTN_INACTIVE_98: RGBA = (98, 98, 98, 255)
BTN_INACTIVE_99: RGBA = (99, 99, 99, 255)
BTN_GREEN: RGBA = (89, 179, 71, 255)
BTN_BLUE_GIFT: RGBA = (71, 129, 179, 255)
BTN_DISCORD_BLUE: RGBA = (113, 124, 247, 255)
BTN_DISCORD_PURPLE: RGBA = (129, 93, 207, 255)
BTN_RED: RGBA = (199, 80, 80, 255)


@dataclass(frozen=True)
class EraseRule:
    """Replace exact target colors inside an inclusive 1x pixel rectangle.

    When `around_color` is set, non-`around_color` entries in `colors` are only erased
    if they are 8-connected neighbors of an `around_color` pixel inside `box`. This
    protects card illustration pixels that happen to share the text's outline color.

    When `inpaint` is True, erased pixels are filled iteratively from the mode of
    adjacent non-erased pixels (skipping `inpaint_exclude`), falling back to `fill`.
    """

    box: Box
    colors: Tuple[RGBA, ...]
    fill: RGBA
    around_color: Optional[RGBA] = None
    inpaint: bool = False
    inpaint_exclude: Tuple[RGBA, ...] = (BLACK,)


@dataclass(frozen=True)
class RectRule:
    """Fill a 1x pixel rectangle (optionally with 1px rounded corners) after erases."""

    box: Box
    fill: RGBA
    rounded: bool = False


@dataclass(frozen=True)
class LabelRule:
    """Render crisp 1-bit Chinese text onto the upscaled image."""

    text: str
    box_1x: Box
    color: RGBA
    align: str = "center"  # "center" | "left" | "right"
    valign: str = "center"  # "center" | "top"
    offset_2x: Tuple[int, int] = (0, 0)
    outline_color: Optional[RGBA] = None
    outline_radius_2x: int = 0
    outline_shape: str = "square"  # "square" (8-conn) | "cross" (4-conn)
    shadow_color: Optional[RGBA] = None
    shadow_offset_2x: Tuple[int, int] = (2, 2)
    letter_spacing_2x: int = 2
    bold_2x: bool = False
    glyph_scale: int = 1
    divider_y_1x: Optional[int] = None
    divider_end_x_1x: Optional[int] = None
    divider_color: Optional[RGBA] = None
    divider_gap_2x: int = 8
    spans: Tuple[Tuple[str, RGBA], ...] = ()


@dataclass(frozen=True)
class TexturePatch:
    source: str
    scale: int = 2
    erases: Tuple[EraseRule, ...] = field(default_factory=tuple)
    rects: Tuple[RectRule, ...] = field(default_factory=tuple)
    labels: Tuple[LabelRule, ...] = field(default_factory=tuple)
    preview_name: str = ""
    preview_crop_1x: Box = (0, 12, 176, 172)
    preserve_bbox_anchors: bool = False
    check_bbox: bool = True


RulePair = Tuple[List[EraseRule], List[LabelRule]]


def menu_patch(
    rel: str,
    *items: RulePair,
    preview_crop_1x: Box = (0, 12, 176, 172),
    preview_name: str = "",
) -> TexturePatch:
    erases: List[EraseRule] = []
    labels: List[LabelRule] = []
    for e_list, l_list in items:
        erases.extend(e_list)
        labels.extend(l_list)
    pname = preview_name or rel.replace("/", "_").replace(".png", "")
    return TexturePatch(
        source=f"assets/minecraft/textures/custom_ui/menus/{rel}",
        erases=tuple(erases),
        labels=tuple(labels),
        preview_name=pname,
        preview_crop_1x=preview_crop_1x,
    )


def asset_patch(
    source: str,
    *items: RulePair,
    rects: Sequence[RectRule] = (),
    preview_crop_1x: Box = (0, 0, 176, 128),
    preview_name: str = "",
    scale: int = 2,
    preserve_bbox_anchors: bool = False,
    check_bbox: bool = True,
) -> TexturePatch:
    erases: List[EraseRule] = []
    labels: List[LabelRule] = []
    for e_list, l_list in items:
        erases.extend(e_list)
        labels.extend(l_list)
    pname = preview_name or source.split("textures/")[-1].replace("/", "_").replace(".png", "")
    return TexturePatch(
        source=source,
        scale=scale,
        erases=tuple(erases),
        rects=tuple(rects),
        labels=tuple(labels),
        preview_name=pname,
        preview_crop_1x=preview_crop_1x,
        preserve_bbox_anchors=preserve_bbox_anchors,
        check_bbox=check_bbox,
    )


def custom_ui_patch(
    rel: str,
    *items: RulePair,
    rects: Sequence[RectRule] = (),
    preview_crop_1x: Box = (0, 0, 176, 144),
    preview_name: str = "",
    scale: int = 2,
    preserve_bbox_anchors: bool = False,
    check_bbox: bool = True,
) -> TexturePatch:
    return asset_patch(
        f"assets/minecraft/textures/custom_ui/{rel}",
        *items,
        rects=rects,
        preview_crop_1x=preview_crop_1x,
        preview_name=preview_name or rel.replace("/", "_").replace(".png", ""),
        scale=scale,
        preserve_bbox_anchors=preserve_bbox_anchors,
        check_bbox=check_bbox,
    )


def nameplate_sheet_patch(
    rel: str,
    rows: int,
    cols: int,
    entries: Sequence[Tuple[int, int, str, str]],
) -> TexturePatch:
    """Patch 64x23 cyan-masked nameplate sprite sheets (bundles/nameplates, crate_store/nameplates)."""
    cyan: RGBA = (0, 255, 255, 255)
    pill_bg: RGBA = (0, 0, 0, 128)
    erases: List[EraseRule] = []
    rects: List[RectRule] = []
    labels: List[LabelRule] = []
    for r, c, line1, line2 in entries:
        cx0 = c * 64
        cy0 = r * 23
        erases.append(
            EraseRule(
                box=(cx0, cy0, cx0 + 63, cy0 + 22),
                colors=(pill_bg, WHITE),
                fill=cyan,
            )
        )
        for idx, line in enumerate((line1, line2)):
            py0 = cy0 + (0 if idx == 0 else 12)
            py1 = py0 + 10
            pw = min(62, max(28, int(len(line) * 10) + 8))
            px0 = cx0 + (64 - pw) // 2
            px1 = px0 + pw - 1
            rects.append(RectRule(box=(px0, py0, px1, py1), fill=pill_bg, rounded=True))
            labels.append(
                LabelRule(
                    text=line,
                    box_1x=(px0, py0, px1, py1),
                    color=WHITE,
                    align="center",
                    valign="center",
                    letter_spacing_2x=2,
                )
            )
    return custom_ui_patch(
        rel,
        (erases, labels),
        rects=rects,
        preview_crop_1x=(0, 0, cols * 64, rows * 23),
    )


def crate_collect_patch(
    stem: str,
    text: str,
    cream_box: Box,
    preview_crop: Box,
) -> TexturePatch:
    x0, y0, x1, y1 = cream_box
    cream_bg: RGBA = (240, 229, 197, 255)
    fg: RGBA = (130, 106, 76, 255)
    sh: RGBA = (186, 165, 134, 255)
    return custom_ui_patch(
        f"crates/{stem}_collect.png",
        (
            [EraseRule(box=(x0 + 2, y0 + 1, x1 - 2, y1 - 1), colors=(fg, sh), fill=cream_bg)],
            [
                LabelRule(
                    text=text,
                    box_1x=(x0 + 2, y0 + 1, x1 - 2, y1 - 1),
                    color=fg,
                    align="center",
                    valign="center",
                    shadow_color=sh,
                    shadow_offset_2x=(2, 2),
                    letter_spacing_2x=2,
                )
            ],
        ),
        preview_crop_1x=preview_crop,
    )


def menu_titles_patch() -> TexturePatch:
    """Patch all 27 20px-tall station/container title bars in custom_ui/menu_titles.png."""
    titles = (
        "红宝石存入",      # 0  RUBY REPOSIT
        "附魔",            # 1  ENCHANTING
        "涂色",            # 2  PAINTING
        "小型箱子",        # 3  SMALL CHEST
        "大型箱子",        # 4  LARGE CHEST
        "合成",            # 5  CRAFTING
        "熔炉",            # 6  FURNACE
        "铁砧",            # 7  REPAIR ANVIL
        "砂轮",            # 8  GRINDSTONE
        "织布机",          # 9  LOOM BENCH
        "烟熏炉",          # 10 SMOKER BLOCK
        "高炉",            # 11 BLAST FURNACE
        "制图台",          # 12 CARTOGRAPHY
        "切石机",          # 13 STONECUTTER
        "领域菜单",        # 14 REALMS MENU
        "重置领域",        # 15 RESET REALM
        "漏斗",            # 16 HOPPER
        "发射器",          # 17 DISPENSER
        "投掷器",          # 18 DROPPER
        "木桶",            # 19 BARREL
        "酿造台",          # 20 BREWING STAND
        "末影箱",          # 21 ENDERCHEST
        "潜影盒",          # 22 SHULKER BOX
        "热气球传送",      # 23 BALLOON TRANSPORT
        "种植箱",          # 24 PLANTER BOX
        "垃圾桶",          # 25 TRASH CAN
        "Cosmo 外观店",    # 26 COSMO'S COSMETICS
    )
    bg: RGBA = (198, 198, 197, 255)
    fg: RGBA = (43, 43, 43, 255)
    erases: List[EraseRule] = []
    labels: List[LabelRule] = []
    for r, title in enumerate(titles):
        ry = r * 20
        erases.append(EraseRule(box=(35, ry + 4, 140, ry + 12), colors=(fg,), fill=bg))
        labels.append(
            LabelRule(
                text=title,
                box_1x=(25, ry + 3, 151, ry + 13),
                color=fg,
                align="center",
                valign="center",
                letter_spacing_2x=2,
            )
        )
    return custom_ui_patch(
        "menu_titles.png",
        (erases, labels),
        preview_crop_1x=(0, 0, 176, 540),
    )


def topbar(
    text: str,
    *,
    has_coin: bool = False,
    color: RGBA = TOPBAR_TEXT_GRAY,
    shadow: RGBA = BLACK,
    spacing: int = 2,
    dy: int = 0,
) -> RulePair:
    erase_rx = 133 if has_coin else 151
    return (
        [
            EraseRule(
                box=(25, 20 + dy, erase_rx - 1, 36 + dy),
                colors=(TOPBAR_TEXT_GRAY, WHITE, BLACK, TOPBAR_SHADOW_DARK),
                fill=TOPBAR_BG,
            )
        ],
        [
            LabelRule(
                text=text,
                box_1x=(24, 18 + dy, 151, 38 + dy),
                color=color,
                align="center",
                valign="center",
                shadow_color=shadow,
                shadow_offset_2x=(2, 2),
                letter_spacing_2x=spacing,
            )
        ],
    )


def button(
    box: Box,
    text: str,
    *,
    fill: RGBA = BTN_ACTIVE,
    fg: RGBA = WHITE,
    active: bool = True,
    erase_colors: Optional[Tuple[RGBA, ...]] = None,
    spacing: int = 2,
) -> RulePair:
    x0, y0, x1, y1 = box
    ec = erase_colors if erase_colors is not None else (fg,)
    ey0 = y0 + 2
    ey1 = y1 - 3 if active else y1 - 2
    ly0 = y0 + 2 if active else y0 + 3
    ly1 = y1 - 3 if active else y1 - 2
    return (
        [EraseRule(box=(x0 + 2, ey0, x1 - 2, ey1), colors=ec, fill=fill)],
        [
            LabelRule(
                text=text,
                box_1x=(x0 + 2, ly0, x1 - 2, ly1),
                color=fg,
                align="center",
                valign="center",
                letter_spacing_2x=spacing,
            )
        ],
    )


def button_flat(
    box: Box,
    text: str,
    *,
    fill: RGBA = BTN_GREEN,
    fg: RGBA = WHITE,
    spacing: int = 2,
) -> RulePair:
    """Button whose outer border is non-black or 1px inset (e.g. white-bordered role overlays)."""
    x0, y0, x1, y1 = box
    return (
        [EraseRule(box=(x0 + 2, y0 + 2, x1 - 2, y1 - 3), colors=(fg,), fill=fill)],
        [
            LabelRule(
                text=text,
                box_1x=(x0 + 2, y0 + 2, x1 - 2, y1 - 3),
                color=fg,
                align="center",
                valign="center",
                letter_spacing_2x=spacing,
            )
        ],
    )


def modal_title(
    text: str,
    y0: int,
    y1: int,
    *,
    color: RGBA = TEXT_DARK,
    bg: RGBA = BG_LIGHT,
    erase_x0: int = 26,
    erase_x1: int = 131,
    center_x0: int = 21,
    center_x1: int = 154,
    spacing: int = 2,
) -> RulePair:
    return (
        [EraseRule(box=(erase_x0, y0, erase_x1, y1), colors=(color,), fill=bg)],
        [
            LabelRule(
                text=text,
                box_1x=(center_x0, y0, center_x1, y1),
                color=color,
                align="center",
                valign="center",
                letter_spacing_2x=spacing,
            )
        ],
    )


def left_label(
    text: str,
    erase_box: Box,
    *,
    render_box: Optional[Box] = None,
    color: RGBA = TEXT_DARK,
    erase_colors: Optional[Tuple[RGBA, ...]] = None,
    bg: RGBA = BG_LIGHT,
    div_y: Optional[int] = None,
    div_end_x: int = 167,
    div_color: Optional[RGBA] = None,
    spacing: int = 2,
) -> RulePair:
    ec = erase_colors if erase_colors is not None else (color,)
    rb = render_box if render_box is not None else erase_box
    erases = [EraseRule(box=erase_box, colors=ec, fill=bg)]
    if div_y is not None:
        dc = div_color if div_color is not None else color
        erases.append(EraseRule(box=(rb[0], div_y, div_end_x, div_y), colors=(dc,), fill=bg))
    return (
        erases,
        [
            LabelRule(
                text=text,
                box_1x=rb,
                color=color,
                align="left",
                valign="center",
                letter_spacing_2x=spacing,
                divider_y_1x=div_y,
                divider_end_x_1x=div_end_x if div_y is not None else None,
                divider_color=(div_color if div_color is not None else color) if div_y is not None else None,
            )
        ],
    )


def center_label(
    text: str,
    erase_box: Box,
    *,
    render_box: Optional[Box] = None,
    color: RGBA = TEXT_DARK_96,
    bg: RGBA = BG_LIGHT,
    spacing: int = 2,
) -> RulePair:
    rb = render_box if render_box is not None else erase_box
    return (
        [EraseRule(box=erase_box, colors=(color,), fill=bg)],
        [
            LabelRule(
                text=text,
                box_1x=rb,
                color=color,
                align="center",
                valign="center",
                letter_spacing_2x=spacing,
            )
        ],
    )


def card_label(
    text: str,
    erase_box: Box,
    render_box: Box,
    *,
    outline: RGBA,
    fill: RGBA,
    fg: RGBA = WHITE,
    around_only: bool = False,
    inpaint: bool = False,
    inpaint_exclude: Tuple[RGBA, ...] = (BLACK,),
    align: str = "left",
    spacing: int = 2,
    outline_radius: int = 1,
) -> RulePair:
    return (
        [
            EraseRule(
                box=erase_box,
                colors=(fg, outline),
                fill=fill,
                around_color=fg if around_only else None,
                inpaint=inpaint,
                inpaint_exclude=inpaint_exclude,
            )
        ],
        [
            LabelRule(
                text=text,
                box_1x=render_box,
                color=fg,
                align=align,
                valign="center",
                outline_color=outline,
                outline_radius_2x=outline_radius,
                outline_shape="square",
                letter_spacing_2x=spacing,
            )
        ],
    )


# ---------------------------------------------------------------------------
# Declarative texture patch table (no Origin Realms artwork embedded).
# ---------------------------------------------------------------------------
PATCHES: Tuple[TexturePatch, ...] = (
    # ======================== 1. Main Menu (1) ========================
    menu_patch(
        "main_menu/background.png",
        topbar("主菜单"),
        card_label(
            "个人资料",
            (11, 117, 47, 127),
            (11, 118, 57, 126),
            outline=(87, 55, 155, 255),
            fill=(146, 108, 224, 255),
            around_only=True,
            inpaint=True,
            inpaint_exclude=(BLACK, (198, 166, 255, 255)),
            align="center",
            spacing=1,
        ),
        card_label(
            "传送导航",
            (64, 117, 99, 127),
            (64, 118, 110, 126),
            outline=(47, 117, 47, 255),
            fill=(89, 179, 71, 255),
            around_only=True,
            inpaint=True,
            inpaint_exclude=(BLACK, (171, 224, 97, 255)),
            align="center",
            spacing=1,
        ),
        card_label(
            "商店",
            (117, 117, 147, 127),
            (117, 118, 163, 126),
            outline=(156, 61, 42, 255),
            fill=(232, 130, 34, 255),
            around_only=True,
            inpaint=True,
            inpaint_exclude=(BLACK, (255, 198, 86, 255)),
            align="center",
            spacing=2,
        ),
        button((8, 146, 113, 161), "加入 Discord 社区", fill=BTN_DISCORD_BLUE, spacing=1),
    ),
    # ======================== 2. Navigator (3) ========================
    menu_patch(
        "navigator/background.png",
        topbar("导航菜单"),
        card_label("公开领域", (13, 53, 81, 63), (15, 54, 81, 62), outline=(36, 72, 122, 255), fill=(54, 142, 201, 255)),
        card_label("开放世界", (95, 53, 151, 64), (97, 54, 162, 62), outline=(38, 94, 38, 255), fill=(89, 179, 71, 255)),
        card_label("传送点", (13, 99, 45, 109), (15, 100, 56, 108), outline=(176, 94, 17, 255), fill=(234, 160, 31, 255)),
        card_label("主城", (95, 99, 127, 111), (97, 100, 134, 108), outline=(110, 38, 55, 255), fill=(191, 74, 74, 255)),
        button((8, 146, 167, 161), "传送到我的领域", fill=BTN_ACTIVE),
    ),
    menu_patch(
        "navigator/no_realm.png",
        topbar("导航菜单"),
        card_label(
            "公开领域",
            (13, 53, 81, 63),
            (15, 54, 81, 62),
            fg=(128, 128, 128, 255),
            outline=(29, 38, 50, 255),
            fill=(45, 67, 82, 255),
        ),
        card_label(
            "开放世界",
            (95, 53, 151, 64),
            (97, 54, 162, 62),
            fg=(128, 128, 128, 255),
            outline=(26, 40, 26, 255),
            fill=(54, 76, 49, 255),
        ),
        card_label(
            "传送点",
            (13, 99, 45, 109),
            (15, 100, 56, 108),
            fg=(128, 128, 128, 255),
            outline=(68, 48, 29, 255),
            fill=(91, 73, 41, 255),
        ),
        card_label(
            "主城",
            (95, 99, 127, 111),
            (97, 100, 134, 108),
            fg=(128, 128, 128, 255),
            outline=(46, 28, 32, 255),
            fill=(81, 52, 52, 255),
        ),
        button((8, 146, 167, 161), "传送到我的领域", fill=BTN_ACTIVE),
    ),
    menu_patch(
        "navigator/public_realms/background.png",
        topbar("公开领域", has_coin=True),
        left_label("精选领域", (8, 46, 92, 54), bg=BG_MID_166),
        left_label("公开领域", (7, 85, 76, 93), bg=BG_LIGHT),
    ),
    # ======================== 3. Profile, Settings & Utility (14) ========================
    menu_patch(
        "profile/homes/background.png",
        modal_title("传送点", 59, 70),
        preview_crop_1x=(16, 48, 160, 168),
    ),
    menu_patch(
        "profile/graves/background.png",
        modal_title("墓碑", 60, 71),
        preview_crop_1x=(16, 48, 160, 128),
    ),
    menu_patch(
        "profile/badge_selection/background.png",
        modal_title("徽章", 60, 71),
        preview_crop_1x=(16, 48, 160, 168),
    ),
    menu_patch(
        "profile/open_worlds/background.png",
        modal_title("开放世界", 40, 51),
        preview_crop_1x=(16, 28, 160, 146),
    ),
    menu_patch(
        "profile/status/background.png",
        left_label("设置状态", (58, 68, 116, 78)),
        preview_crop_1x=(0, 48, 176, 148),
    ),
    menu_patch(
        "profile/journal/archeology_background.png",
        topbar("图鉴日志"),
        left_label("考古", (7, 65, 65, 74), render_box=(8, 66, 65, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "profile/journal/fishing_background.png",
        topbar("图鉴日志"),
        left_label("钓鱼", (7, 65, 42, 74), render_box=(8, 66, 42, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "profile/settings/page_1.png",
        topbar("个人设置"),
        button((93, 45, 167, 60), "绑定 Discord", spacing=1),
        left_label("设置", (7, 65, 48, 74), render_box=(8, 66, 48, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "profile/settings/page_2.png",
        topbar("个人设置"),
        button((93, 45, 167, 60), "绑定 Discord", spacing=1),
        left_label("设置", (7, 65, 48, 74), render_box=(8, 66, 48, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "profile/settings/page_3.png",
        button((8, 45, 59, 60), "已屏蔽", fill=BTN_RED),
        button((62, 45, 113, 60), "Discord", fill=BTN_DISCORD_PURPLE, spacing=1),
        left_label(
            "个人资料 > 设置",
            (7, 65, 92, 74),
            render_box=(8, 66, 120, 73),
            color=TEXT_DARK_85,
            erase_colors=(TEXT_DARK_85, TEXT_GRAY_139),
            div_y=70,
            div_end_x=168,
            div_color=TEXT_DARK_85,
            spacing=1,
        ),
    ),
    menu_patch(
        "profile/settings/unlink_discord.png",
        button((93, 45, 167, 60), "解绑 Discord", fill=BTN_RED, spacing=1),
        preview_crop_1x=(86, 40, 174, 66),
    ),
    menu_patch(
        "salvaging/background.png",
        left_label("分解", (9, 15, 52, 26), color=TEXT_DARK_85, bg=BG_LIGHT_199),
        preview_crop_1x=(0, 6, 176, 86),
    ),
    menu_patch(
        "jukebox/background.png",
        left_label("唱片机", (7, 20, 52, 30), color=TEXT_DARK_88, bg=BG_LIGHT),
        preview_crop_1x=(0, 10, 176, 112),
    ),
    menu_patch(
        "color_modal.png",
        modal_title("颜色", 59, 70),
        preview_crop_1x=(16, 48, 160, 146),
    ),
    # ======================== 4. Social / Party (5) ========================
    menu_patch(
        "social/background.png",
        topbar("社交"),
        button((8, 45, 59, 60), "队伍", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
    ),
    menu_patch(
        "social/party_on.png",
        button((8, 45, 59, 60), "队伍", fill=BTN_ACTIVE, fg=WHITE, active=True, spacing=4),
        preview_crop_1x=(4, 40, 64, 66),
    ),
    menu_patch(
        "social/blocked/background.png",
        topbar("社交"),
        left_label("已屏蔽玩家", (7, 45, 90, 54), render_box=(8, 46, 90, 53), div_y=50, div_end_x=167),
    ),
    menu_patch(
        "social/edit_member.png",
        modal_title("编辑成员", 77, 87),
        preview_crop_1x=(16, 66, 160, 128),
    ),
    menu_patch(
        "social/edit_party.png",
        modal_title("队伍", 59, 70),
        preview_crop_1x=(16, 48, 160, 128),
    ),
    # ======================== 5. Store (18) ========================
    menu_patch(
        "store/background.png",
        topbar("商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
        card_label(
            "会员等级",
            (100, 81, 132, 91),
            (102, 82, 162, 90),
            outline=(189, 101, 18, 255),
            fill=(238, 167, 29, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (255, 224, 107, 255)),
        ),
        card_label(
            "宝箱",
            (100, 117, 136, 127),
            (102, 118, 162, 126),
            outline=(47, 117, 47, 255),
            fill=(89, 179, 71, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (171, 224, 97, 255)),
        ),
    ),
    # Item-model overlay mask drawn on top of the 3D bundle preview in Store home (dy = -6 vs store/background.png).
    asset_patch(
        "assets/minecraft/textures/custom/ui/bundles/store_display_mask.png",
        topbar("商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK, dy=-6),
        card_label(
            "会员等级",
            (100, 75, 132, 85),
            (102, 76, 162, 84),
            outline=(189, 101, 18, 255),
            fill=(231, 158, 31, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (252, 213, 106, 255), (255, 224, 107, 255)),
        ),
        card_label(
            "宝箱",
            (100, 111, 136, 121),
            (102, 112, 162, 120),
            outline=(47, 117, 47, 255),
            fill=(89, 179, 71, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (171, 224, 97, 255)),
        ),
        preview_crop_1x=(0, 8, 176, 128),
    ),
    menu_patch(
        "store/bundles/background.png",
        button((97, 146, 148, 161), "购买", fill=BTN_GREEN, spacing=4),
    ),
    menu_patch(
        "store/bundles/buy_inactive.png",
        button((97, 146, 148, 161), "购买", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
        preview_crop_1x=(90, 140, 155, 166),
    ),
    menu_patch(
        "store/cosmetics/background.png",
        topbar("饰品商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    menu_patch(
        "store/crates/background.png",
        topbar("宝箱商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    menu_patch(
        "store/crates/background_buy.png",
        button((79, 146, 148, 161), "购买", fill=BTN_GREEN, spacing=4),
    ),
    menu_patch(
        "store/crates/buy_inactive.png",
        button((79, 146, 148, 161), "购买", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
        preview_crop_1x=(72, 140, 155, 166),
    ),
    menu_patch(
        "store/direct/background_buy.png",
        button((62, 146, 130, 161), "购买", fill=BTN_GREEN, spacing=4),
    ),
    menu_patch(
        "store/direct/buy_inactive.png",
        button((62, 146, 130, 161), "购买", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
        preview_crop_1x=(56, 140, 136, 166),
    ),
    menu_patch(
        "store/furniture/background.png",
        topbar("家具商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    menu_patch(
        "store/gestures/background.png",
        topbar("动作商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    menu_patch(
        "store/gifting/background.png",
        modal_title("赠送给好友", 60, 71),
        button((44, 146, 131, 161), "赠送", fill=BTN_BLUE_GIFT, spacing=4),
        preview_crop_1x=(16, 48, 160, 168),
    ),
    menu_patch(
        "store/gifting/gift_inactive.png",
        button((44, 146, 131, 161), "赠送", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
        preview_crop_1x=(38, 140, 138, 166),
    ),
    menu_patch(
        "store/orbucks/background.png",
        topbar("OR 币", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
        button((8, 147, 167, 162), "打开网页商店"),
    ),
    menu_patch(
        "store/profiles/background.png",
        topbar("资料主题商店", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    menu_patch(
        "store/profiles/background_buy.png",
        topbar("购买资料主题", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
        button((62, 146, 130, 161), "购买", fill=BTN_GREEN, spacing=4),
    ),
    menu_patch(
        "store/profiles/buy_inactive.png",
        button((62, 146, 130, 161), "购买", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
        preview_crop_1x=(56, 140, 136, 166),
    ),
    menu_patch(
        "store/ranks/background.png",
        topbar("会员等级", has_coin=True, color=WHITE, shadow=TOPBAR_SHADOW_DARK),
    ),
    # ======================== 6. Auction House (6) ========================
    menu_patch(
        "auction_house/background.png",
        topbar("拍卖行", shadow=TOPBAR_SHADOW_DARK),
        button((8, 45, 71, 60), "我的上架"),
        left_label("商品列表", (7, 65, 48, 74)),
    ),
    menu_patch(
        "auction_house/background_large.png",
        button((26, 21, 89, 36), "我的上架"),
    ),
    menu_patch(
        "auction_house/search.png",
        topbar("拍卖行", shadow=TOPBAR_SHADOW_DARK),
        button((8, 45, 71, 60), "我的上架"),
    ),
    menu_patch(
        "auction_house/buy_listing/background.png",
        topbar("拍卖行", shadow=TOPBAR_SHADOW_DARK),
        left_label("购买商品", (7, 48, 63, 57), render_box=(8, 49, 63, 56), div_y=53, div_end_x=167),
        button((8, 118, 59, 133), "购买", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
        button((8, 146, 168, 161), "卖家的更多商品"),
    ),
    menu_patch(
        "auction_house/buy_listing/buy_active.png",
        button((8, 118, 59, 133), "购买", fill=BTN_GREEN, spacing=4),
        preview_crop_1x=(4, 112, 65, 138),
    ),
    menu_patch(
        "auction_house/listing/listing_modal.png",
        button((43, 145, 132, 160), "拍卖记录"),
        preview_crop_1x=(16, 48, 160, 168),
    ),
    # ======================== 7. Wardrobe & Tokens (24) ========================
    menu_patch(
        "wardrobe/background.png",
        topbar("衣橱"),
        card_label(
            "主题",
            (11, 81, 49, 91),
            (11, 82, 57, 90),
            outline=(105, 54, 150, 255),
            fill=(189, 97, 232, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (238, 162, 255, 255)),
            align="center",
        ),
        card_label(
            "套装",
            (65, 81, 100, 91),
            (64, 82, 110, 90),
            outline=(43, 87, 148, 255),
            fill=(54, 142, 201, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (65, 208, 236, 255)),
            align="center",
        ),
        card_label(
            "动作",
            (11, 118, 53, 128),
            (11, 119, 57, 127),
            outline=(46, 116, 46, 255),
            fill=(89, 179, 71, 255),
            around_only=True,
            inpaint=True,
            inpaint_exclude=(BLACK, (171, 224, 97, 255)),
            align="center",
        ),
        card_label(
            "饰品",
            (65, 118, 109, 128),
            (64, 119, 110, 127),
            outline=(46, 143, 145, 255),
            fill=(65, 198, 196, 255),
            around_only=True,
            inpaint=True,
            inpaint_exclude=(BLACK, (130, 238, 230, 255)),
            align="center",
        ),
        card_label(
            "商店",
            (118, 118, 148, 128),
            (117, 119, 163, 127),
            outline=(156, 61, 42, 255),
            fill=(232, 130, 34, 255),
            inpaint=True,
            inpaint_exclude=(BLACK, (255, 198, 86, 255)),
            align="center",
        ),
        button((9, 146, 77, 161), "兑换", spacing=4),
        button((99, 146, 167, 161), "提取", spacing=4),
    ),
    menu_patch(
        "wardrobe/cosmetics/background_hats.png",
        topbar("饰品"),
        button((116, 45, 167, 60), "套装", spacing=4),
        left_label("帽子", (7, 65, 32, 74)),
    ),
    menu_patch(
        "wardrobe/cosmetics/background_back_swags.png",
        topbar("饰品"),
        button((116, 45, 167, 60), "套装", spacing=4),
        left_label("背饰", (7, 65, 66, 74)),
    ),
    menu_patch(
        "wardrobe/cosmetics/background_balloons.png",
        topbar("饰品"),
        button((116, 45, 167, 60), "套装", spacing=4),
        left_label("气球", (7, 65, 52, 74)),
    ),
    menu_patch(
        "wardrobe/cosmetics/background_props.png",
        topbar("饰品"),
        button((116, 45, 167, 60), "套装", spacing=4),
        left_label("道具", (7, 65, 40, 74)),
    ),
    menu_patch(
        "wardrobe/cosmetics/customizing/background.png",
        topbar("自定义"),
        button((26, 146, 77, 161), "预览", spacing=4),
        button((98, 146, 149, 161), "装备", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
    ),
    menu_patch(
        "wardrobe/cosmetics/customizing/background_color.png",
        topbar("自定义"),
        button((26, 146, 77, 161), "预览", spacing=4),
        button((98, 146, 149, 161), "装备", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
    ),
    menu_patch(
        "wardrobe/cosmetics/customizing/equip_active.png",
        button((98, 146, 149, 161), "装备", spacing=4),
        preview_crop_1x=(92, 140, 155, 166),
    ),
    menu_patch(
        "wardrobe/gestures/background.png",
        topbar("动作"),
        button((116, 45, 167, 60), "查看全部"),
    ),
    menu_patch(
        "wardrobe/gestures/background_all.png",
        topbar("动作"),
    ),
    menu_patch(
        "wardrobe/outfits/background.png",
        topbar("套装"),
    ),
    menu_patch(
        "wardrobe/outfits/name_outfit/background.png",
        left_label("命名套装", (58, 68, 118, 78)),
        preview_crop_1x=(0, 48, 176, 148),
    ),
    menu_patch(
        "wardrobe/tokens/background.png",
        topbar("代币"),
        button((62, 79, 113, 94), "兑换", spacing=4),
        center_label("或", (80, 100, 98, 110), render_box=(62, 100, 113, 109), color=TEXT_DARK_96),
        button((62, 115, 113, 130), "提取", spacing=4),
    ),
    menu_patch(
        "wardrobe/tokens/redeem/background.png",
        topbar("兑换代币"),
        button((62, 114, 113, 129), "兑换", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
    ),
    menu_patch(
        "wardrobe/tokens/redeem/redeem_active.png",
        button((62, 114, 113, 129), "兑换", spacing=4),
        preview_crop_1x=(56, 108, 120, 135),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/background.png",
        topbar("提取代币"),
        center_label("选择提取类型", (30, 61, 150, 72), render_box=(20, 62, 156, 71), color=TEXT_DARK_96),
        button((52, 79, 123, 94), "饰品", spacing=4),
        button((52, 97, 123, 112), "炫彩", spacing=4),
        button((52, 115, 123, 130), "动作", spacing=4),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/cosmetics/title_withdraw_tokens.png",
        topbar("提取代币"),
        preview_crop_1x=(0, 12, 176, 46),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/cosmetics/withdraw_active.png",
        button((116, 45, 167, 60), "提取", spacing=4),
        preview_crop_1x=(110, 40, 173, 66),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/cosmetics/withdraw_inactive.png",
        button((116, 45, 167, 60), "提取", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
        preview_crop_1x=(110, 40, 173, 66),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/finishes/background.png",
        topbar("提取代币"),
        button((116, 45, 167, 60), "提取", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/finishes/title_withdraw_tokens.png",
        topbar("提取代币"),
        preview_crop_1x=(0, 12, 176, 66),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/finishes/withdraw_active.png",
        button((116, 45, 167, 60), "提取", spacing=4),
        preview_crop_1x=(110, 40, 173, 66),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/gestures/background.png",
        topbar("提取代币"),
        button((116, 45, 167, 60), "提取", fill=BTN_INACTIVE_98, fg=TEXT_DARK_62, active=False, spacing=4),
    ),
    menu_patch(
        "wardrobe/tokens/withdraw/gestures/withdraw_active.png",
        button((116, 45, 167, 60), "提取", spacing=4),
        preview_crop_1x=(110, 40, 173, 66),
    ),
    # ======================== 8. Badges (6) ========================
    menu_patch(
        "badges/background_challenge.png",
        topbar("徽章", color=WHITE),
        left_label("挑战", (7, 65, 62, 74), render_box=(8, 66, 62, 73), color=BLACK, div_y=70, div_end_x=167, div_color=LINE_BADGE),
    ),
    menu_patch(
        "badges/background_discovery.png",
        topbar("徽章", color=WHITE),
        left_label("探索", (7, 65, 66, 74), render_box=(8, 66, 66, 73), color=BLACK, div_y=70, div_end_x=167, div_color=LINE_BADGE),
    ),
    menu_patch(
        "badges/background_progress.png",
        topbar("徽章", color=WHITE),
        left_label("我的进度", (7, 65, 72, 74), render_box=(8, 66, 72, 73), color=BLACK, div_y=70, div_end_x=167, div_color=LINE_BADGE),
    ),
    menu_patch(
        "badges/badge_recap/background.png",
        modal_title("徽章回顾", 59, 70),
        preview_crop_1x=(16, 48, 160, 146),
    ),
    menu_patch(
        "badges/locked_by/background.png",
        modal_title("前置条件", 77, 88),
        preview_crop_1x=(16, 66, 160, 128),
    ),
    menu_patch(
        "badges/rewards/background.png",
        modal_title("物品奖励", 77, 87),
        preview_crop_1x=(16, 66, 160, 128),
    ),
    # ======================== 9. Realms (11) ========================
    menu_patch(
        "realms/access/background_members.png",
        topbar("我的领域"),
        left_label("领域权限", (7, 65, 76, 74), render_box=(8, 66, 76, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "realms/access/background_in_realm.png",
        topbar("我的领域"),
        left_label("领域权限", (7, 65, 76, 74), render_box=(8, 66, 76, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "realms/access/background_banned.png",
        topbar("我的领域"),
        left_label("领域权限", (7, 65, 76, 74), render_box=(8, 66, 76, 73), div_y=70, div_end_x=167),
    ),
    menu_patch(
        "realms/access/edit_member/background.png",
        modal_title("编辑成员", 60, 71),
        button((62, 96, 113, 111), "信任成员"),
        button((62, 111, 113, 126), "常驻成员"),
        preview_crop_1x=(16, 48, 160, 146),
    ),
    menu_patch(
        "realms/access/edit_member/role_trusted.png",
        button_flat((62, 96, 113, 111), "信任成员", fill=BTN_GREEN),
        preview_crop_1x=(56, 90, 120, 117),
    ),
    menu_patch(
        "realms/access/edit_member/role_resident.png",
        button_flat((62, 111, 113, 126), "常驻成员", fill=BTN_GREEN),
        preview_crop_1x=(56, 105, 120, 132),
    ),
    menu_patch(
        "realms/access/edit_player/background.png",
        modal_title("编辑玩家", 60, 71),
        button((62, 96, 113, 111), "邀请", spacing=4),
        preview_crop_1x=(16, 48, 160, 130),
    ),
    menu_patch(
        "realms/access/edit_player/invite_off.png",
        button((62, 96, 113, 111), "邀请", fill=BTN_INACTIVE_99, fg=TEXT_DARK, active=False, spacing=4),
        preview_crop_1x=(56, 90, 120, 117),
    ),
    menu_patch(
        "realms/home/settings/background.png",
        topbar("领域设置"),
        left_label("访问权限:", (7, 46, 48, 55), render_box=(8, 46, 92, 54)),
        left_label("聊天:", (7, 64, 34, 73), render_box=(8, 64, 92, 72)),
        left_label("离线访问:", (7, 82, 84, 91), render_box=(8, 82, 92, 90)),
        left_label("出生点:", (7, 100, 70, 110), render_box=(8, 100, 92, 109)),
        button((100, 98, 167, 113), "设为出生点"),
        left_label("气球颜色:", (7, 118, 78, 127), render_box=(8, 118, 92, 126)),
        button((100, 116, 167, 131), "颜色", spacing=4),
        left_label("重置维度:", (7, 149, 89, 158), render_box=(8, 149, 98, 157)),
    ),
    menu_patch(
        "realms/home/settings/preset_modal.png",
        modal_title("选择预设", 59, 70),
        preview_crop_1x=(16, 48, 160, 128),
    ),
    menu_patch(
        "realms/home/settings/reset_confirm.png",
        modal_title("重置维度", 59, 70),
        preview_crop_1x=(16, 48, 160, 128),
    ),
    menu_patch(
        "preview_disc/background.png",
        topbar("乐器", spacing=4),
        preview_crop_1x=(0, 12, 176, 120),
    ),
    # ======================== 13. Badges & Enchanting Sidebar (4) ========================
    custom_ui_patch(
        "badges/streaks_button_accept_on.png",
        (
            [EraseRule(box=(66, 30, 109, 40), colors=(WHITE,), fill=BTN_GREEN)],
            [LabelRule(text="接受", box_1x=(64, 30, 111, 40), color=WHITE, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(50, 17, 126, 47),
    ),
    custom_ui_patch(
        "badges/streaks_button_accept_off.png",
        (
            [EraseRule(box=(66, 30, 109, 40), colors=((135, 135, 135, 255),), fill=(61, 81, 60, 255))],
            [
                LabelRule(
                    text="接受",
                    box_1x=(64, 30, 111, 41),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=4,
                )
            ],
        ),
        preview_crop_1x=(50, 17, 126, 47),
    ),
    custom_ui_patch(
        "badges/main_menu.png",
        (
            [EraseRule(box=(55, 4, 145, 12), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255))],
            [LabelRule(text="玩家徽章", box_1x=(37, 3, 160, 13), color=(43, 43, 43, 255), letter_spacing_2x=2)],
        ),
        preview_crop_1x=(0, 0, 196, 99),
    ),
    custom_ui_patch(
        "sidebar_enchant_gui.png",
        (
            [
                EraseRule(
                    box=(8, 13, 90, 122),
                    colors=(
                        (122, 114, 110, 255),
                        (217, 202, 195, 255),
                        (224, 80, 80, 255),
                        (230, 184, 104, 255),
                        (79, 179, 84, 255),
                        (7, 7, 7, 255),
                    ),
                    fill=(33, 33, 33, 255),
                )
            ],
            [
                LabelRule(
                    text="使用附魔书",
                    box_1x=(8, 15, 90, 22),
                    color=(230, 184, 104, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="为你的工具和",
                    box_1x=(8, 25, 90, 32),
                    color=(122, 114, 110, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="护甲附魔！",
                    box_1x=(8, 35, 90, 42),
                    color=(122, 114, 110, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="需要红宝石",
                    box_1x=(8, 52, 90, 59),
                    color=(224, 80, 80, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="与经验等级",
                    box_1x=(8, 62, 90, 69),
                    color=(79, 179, 84, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="才可进行附魔。",
                    box_1x=(8, 72, 90, 79),
                    color=(122, 114, 110, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="使用铁砧将",
                    box_1x=(8, 91, 90, 98),
                    color=(217, 202, 195, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="附魔应用到",
                    box_1x=(8, 101, 90, 108),
                    color=(217, 202, 195, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="你的物品上。",
                    box_1x=(8, 111, 90, 118),
                    color=(217, 202, 195, 255),
                    shadow_color=(7, 7, 7, 255),
                    letter_spacing_2x=1,
                ),
            ],
        ),
        preview_crop_1x=(0, 4, 99, 138),
    ),
    # ======================== 14. 27 Container & Station Title Bars (1 sheet) ========================
    menu_titles_patch(),
    # ======================== 15. Player Trading (10) ========================
    custom_ui_patch(
        "trading/trading_main.png",
        (
            [
                EraseRule(box=(6, 48, 30, 57), colors=((84, 84, 84, 255),), fill=BG_LIGHT),
                EraseRule(box=(134, 48, 170, 57), colors=((84, 84, 84, 255),), fill=BG_LIGHT),
            ],
            [
                LabelRule(text="你", box_1x=(7, 48, 55, 56), color=(84, 84, 84, 255), align="left"),
                LabelRule(text="对方", box_1x=(120, 48, 168, 56), color=(84, 84, 84, 255), align="right"),
            ],
        ),
        preview_crop_1x=(0, 15, 176, 144),
    ),
    custom_ui_patch(
        "trading/trading_confirm.png",
        (
            [EraseRule(box=(68, 28, 107, 36), colors=(WHITE,), fill=BTN_GREEN)],
            [LabelRule(text="确认", box_1x=(64, 27, 111, 37), color=WHITE, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(56, 17, 120, 41),
    ),
    *(
        custom_ui_patch(
            f"trading/{fname}",
            (
                [
                    EraseRule(box=(68, 28, 107, split_y), colors=(WHITE,), fill=(191, 74, 74, 255))
                    for split_y in (top_end,)
                    if split_y >= 28
                ]
                + [
                    EraseRule(box=(68, max(28, top_end + 1), 107, 36), colors=(WHITE,), fill=(223, 165, 165, 255))
                    for _ in (0,)
                    if top_end < 36
                ],
                [LabelRule(text="取消", box_1x=(64, 27, 111, 37), color=WHITE, letter_spacing_2x=4)],
            ),
            preview_crop_1x=(56, 17, 120, 41),
        )
        for fname, top_end in (
            ("trading_cancel.png", 36),
            ("trading_cancel_1.png", 36),
            ("trading_cancel_2.png", 35),
            ("trading_cancel_3.png", 33),
            ("trading_cancel_4.png", 30),
            ("trading_cancel_5.png", 29),
            ("trading_cancel_6.png", 27),
            ("trading_cancel_7.png", 26),
        )
    ),
    # ======================== 16. Dungeons & Bosses (22) ========================
    custom_ui_patch(
        "dungeons/dungeon_party_confirm.png",
        (
            [
                EraseRule(box=(45, 9, 130, 17), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255)),
                EraseRule(box=(29, 57, 74, 68), colors=(WHITE,), fill=(108, 185, 73, 255)),
                EraseRule(box=(101, 57, 146, 68), colors=(WHITE,), fill=(183, 72, 72, 255)),
            ],
            [
                LabelRule(text="地牢队伍", box_1x=(24, 8, 150, 18), color=(43, 43, 43, 255)),
                LabelRule(text="确认", box_1x=(28, 57, 75, 68), color=WHITE, letter_spacing_2x=4),
                LabelRule(text="解散", box_1x=(100, 57, 147, 68), color=WHITE, letter_spacing_2x=4),
            ],
        ),
        preview_crop_1x=(0, 5, 176, 79),
    ),
    custom_ui_patch(
        "dungeons/dungeon_party_create.png",
        (
            [
                EraseRule(box=(45, 9, 130, 17), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255)),
                EraseRule(box=(29, 57, 74, 68), colors=(WHITE,), fill=(108, 185, 73, 255)),
                EraseRule(box=(101, 57, 146, 68), colors=((84, 84, 84, 255),), fill=(105, 105, 105, 255)),
            ],
            [
                LabelRule(text="地牢队伍", box_1x=(24, 8, 150, 18), color=(43, 43, 43, 255)),
                LabelRule(text="创建", box_1x=(28, 57, 75, 68), color=WHITE, letter_spacing_2x=4),
                LabelRule(text="解散", box_1x=(100, 57, 147, 68), color=(84, 84, 84, 255), letter_spacing_2x=4),
            ],
        ),
        preview_crop_1x=(0, 5, 176, 79),
    ),
    custom_ui_patch(
        "dungeons/dungeon_party_disband.png",
        (
            [
                EraseRule(box=(45, 9, 130, 17), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255)),
                EraseRule(box=(29, 57, 74, 68), colors=((84, 84, 84, 255),), fill=(105, 105, 105, 255)),
                EraseRule(box=(101, 57, 146, 68), colors=(WHITE,), fill=(183, 72, 72, 255)),
            ],
            [
                LabelRule(text="地牢队伍", box_1x=(24, 8, 150, 18), color=(43, 43, 43, 255)),
                LabelRule(text="确认", box_1x=(28, 57, 75, 68), color=(84, 84, 84, 255), letter_spacing_2x=4),
                LabelRule(text="解散", box_1x=(100, 57, 147, 68), color=WHITE, letter_spacing_2x=4),
            ],
        ),
        preview_crop_1x=(0, 5, 176, 79),
    ),
    custom_ui_patch(
        "dungeons/dungeon_party_leave.png",
        (
            [
                EraseRule(box=(45, 9, 130, 17), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255)),
                EraseRule(box=(29, 57, 74, 68), colors=((84, 84, 84, 255),), fill=(105, 105, 105, 255)),
                EraseRule(box=(101, 57, 146, 68), colors=(WHITE,), fill=(183, 72, 72, 255)),
            ],
            [
                LabelRule(text="地牢队伍", box_1x=(24, 8, 150, 18), color=(43, 43, 43, 255)),
                LabelRule(text="确认", box_1x=(28, 57, 75, 68), color=(84, 84, 84, 255), letter_spacing_2x=4),
                LabelRule(text="离开", box_1x=(100, 57, 147, 68), color=WHITE, letter_spacing_2x=4),
            ],
        ),
        preview_crop_1x=(0, 5, 176, 79),
    ),
    custom_ui_patch(
        "dungeons/dungeon_reward_collection.png",
        (
            [EraseRule(box=(36, 9, 140, 17), colors=((43, 43, 43, 255),), fill=(198, 198, 197, 255))],
            [LabelRule(text="地牢奖励领取", box_1x=(24, 8, 150, 18), color=(43, 43, 43, 255))],
        ),
        preview_crop_1x=(0, 5, 176, 118),
    ),
    custom_ui_patch(
        "dungeons/dungeon_rewards/base.png",
        (
            [
                EraseRule(box=(72, 52, 104, 61), colors=((135, 135, 135, 255),), fill=(105, 88, 74, 255)),
                EraseRule(box=(8, 67, 94, 75), colors=((105, 105, 105, 255),), fill=BG_LIGHT),
            ],
            [
                LabelRule(
                    text="跳过",
                    box_1x=(64, 51, 111, 62),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=4,
                ),
                LabelRule(
                    text="选择一项奖励",
                    box_1x=(10, 67, 130, 75),
                    color=(105, 105, 105, 255),
                    align="left",
                ),
            ],
        ),
        preview_crop_1x=(0, 14, 176, 126),
    ),
    *(
        custom_ui_patch(
            f"dungeons/dungeon_rewards/{fname}",
            (
                [
                    EraseRule(
                        box=(75, 52, 100, 61),
                        colors=(WHITE,),
                        fill=(234, 160, 31, 255),
                        inpaint=True,
                    )
                ],
                [LabelRule(text="跳过", box_1x=(64, 51, 111, 61), color=WHITE, letter_spacing_2x=4)],
            ),
            preview_crop_1x=(56, 46, 120, 65),
        )
        for fname in (
            "skip.png",
            *(f"skip_{i}.png" for i in range(1, 15)),
        )
    ),
    custom_ui_patch(
        "dungeons/boss_title.png",
        (
            [EraseRule(box=(15, 0, 90, 13), colors=(WHITE, (29, 29, 29, 255)), fill=(0, 0, 0, 0))],
            [
                LabelRule(
                    text="掠夺者",
                    box_1x=(16, 0, 89, 13),
                    color=WHITE,
                    shadow_color=(29, 29, 29, 255),
                    shadow_offset_2x=(2, 2),
                    bold_2x=True,
                    letter_spacing_2x=4,
                )
            ],
        ),
        preview_crop_1x=(0, 0, 91, 14),
        preserve_bbox_anchors=True,
    ),
    # ======================== 17. Store, Bundles, Crates & Event Pass (31) ========================
    custom_ui_patch(
        "store/main.png",
        (
            [
                EraseRule(box=(126, 148, 158, 157), colors=(WHITE,), fill=BTN_GREEN),
                EraseRule(
                    box=(12, 171, 162, 214),
                    colors=((249, 249, 249, 255), (157, 195, 237, 255)),
                    fill=(31, 17, 30, 255),
                ),
            ],
            [
                LabelRule(text="购买", box_1x=(118, 147, 165, 157), color=WHITE, letter_spacing_2x=4),
                LabelRule(
                    text="使用 OR币",
                    box_1x=(14, 172, 162, 181),
                    color=(249, 249, 249, 255),
                    align="left",
                ),
                LabelRule(
                    text="OR币 可用于前往起源群岛",
                    box_1x=(14, 184, 162, 193),
                    color=(157, 195, 237, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="喷泉精灵处购买各种",
                    box_1x=(14, 194, 162, 203),
                    color=(157, 195, 237, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="主题补给箱！",
                    box_1x=(14, 204, 162, 213),
                    color=(157, 195, 237, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
            ],
        ),
        preview_crop_1x=(0, 140, 176, 227),
    ),
    custom_ui_patch(
        "store/checkout_button_off.png",
        (
            [EraseRule(box=(126, 148, 158, 157), colors=((135, 135, 135, 255),), fill=(61, 81, 60, 255))],
            [
                LabelRule(
                    text="购买",
                    box_1x=(118, 147, 165, 158),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=4,
                )
            ],
        ),
        preview_crop_1x=(110, 144, 176, 161),
    ),
    custom_ui_patch(
        "bundles/main.png",
        (
            [
                EraseRule(box=(126, 148, 158, 157), colors=(WHITE,), fill=BTN_GREEN),
                EraseRule(
                    box=(12, 171, 164, 214),
                    colors=(
                        WHITE,
                        (75, 63, 74, 255),
                        (157, 195, 237, 255),
                        (56, 53, 71, 255),
                    ),
                    fill=(31, 17, 30, 255),
                ),
            ],
            [
                LabelRule(text="购买", box_1x=(118, 147, 165, 157), color=WHITE, letter_spacing_2x=4),
                LabelRule(
                    text="提升炫彩获取几率！",
                    box_1x=(14, 172, 162, 181),
                    color=WHITE,
                    shadow_color=(75, 63, 74, 255),
                    align="left",
                ),
                LabelRule(
                    text="单次购买 3 份及以上本组合包，",
                    box_1x=(14, 184, 164, 193),
                    color=(157, 195, 237, 255),
                    shadow_color=(56, 53, 71, 255),
                    align="left",
                    letter_spacing_2x=0,
                ),
                LabelRule(
                    text="炫彩获取几率将从 2%",
                    box_1x=(14, 194, 164, 203),
                    color=(157, 195, 237, 255),
                    shadow_color=(56, 53, 71, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="提升至 4%！",
                    box_1x=(14, 204, 164, 213),
                    color=(157, 195, 237, 255),
                    shadow_color=(56, 53, 71, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
            ],
        ),
        preview_crop_1x=(0, 140, 176, 227),
    ),
    custom_ui_patch(
        "bundles/buy_button_off.png",
        (
            [EraseRule(box=(126, 148, 158, 157), colors=((135, 135, 135, 255),), fill=(61, 81, 60, 255))],
            [
                LabelRule(
                    text="购买",
                    box_1x=(118, 147, 165, 158),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=4,
                )
            ],
        ),
        preview_crop_1x=(110, 144, 176, 161),
    ),
    nameplate_sheet_patch(
        "bundles/nameplates.png",
        rows=2,
        cols=4,
        entries=(
            (0, 0, "复古像素", "组合包"),
            (0, 1, "朋克摇滚", "组合包"),
            (0, 2, "五一盛典", "组合包"),
            (0, 3, "天境", "先驱者"),
            (1, 0, "春日", "组合包"),
            (1, 1, "夏日", "组合包"),
            (1, 2, "苍白花园", "组合包"),
            (1, 3, "扭曲泰坦", "组合包"),
        ),
    ),
    custom_ui_patch(
        "crate_store/package.png",
        (
            [EraseRule(box=(104, 117, 160, 125), colors=(WHITE,), fill=BTN_GREEN)],
            [LabelRule(text="购买", box_1x=(100, 116, 165, 126), color=WHITE, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(0, 18, 176, 144),
    ),
    custom_ui_patch(
        "crate_store/purchase_contents.png",
        (
            [EraseRule(box=(48, 46, 132, 56), colors=(TEXT_DARK_85,), fill=BG_LIGHT)],
            [LabelRule(text="补给箱内容", box_1x=(42, 46, 140, 56), color=TEXT_DARK_85)],
        ),
        preview_crop_1x=(0, 40, 176, 144),
    ),
    custom_ui_patch(
        "crate_store/store_insufficient_button.png",
        (
            [EraseRule(box=(102, 117, 163, 126), colors=((135, 135, 135, 255),), fill=(61, 81, 60, 255))],
            [
                LabelRule(
                    text="余额不足",
                    box_1x=(100, 116, 165, 127),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=2,
                )
            ],
        ),
        preview_crop_1x=(96, 112, 176, 130),
    ),
    nameplate_sheet_patch(
        "crate_store/nameplates.png",
        rows=9,
        cols=4,
        entries=(
            (0, 0, "西部", "补给箱"),
            (0, 1, "动物", "补给箱"),
            (0, 2, "卫浴", "补给箱"),
            (0, 3, "商务", "补给箱"),
            (1, 0, "快餐", "补给箱"),
            (1, 1, "游乐园", "补给箱"),
            (1, 2, "花园", "补给箱"),
            (1, 3, "中世纪", "补给箱"),
            (2, 0, "太空", "补给箱"),
            (2, 1, "巫师", "补给箱"),
            (2, 2, "海洋", "补给箱"),
            (2, 3, "海滩", "补给箱"),
            (3, 0, "亚特兰蒂斯", "补给箱"),
            (3, 1, "惊悚", "补给箱"),
            (3, 2, "哥特", "补给箱"),
            (3, 3, "亡灵节", "补给箱"),
            (4, 0, "采矿", "补给箱"),
            (4, 1, "建筑", "补给箱"),
            (4, 2, "厨房", "补给箱"),
            (4, 3, "露营", "补给箱"),
            (5, 0, "丰收", "补给箱"),
            (5, 1, "玩具", "补给箱"),
            (5, 2, "凛冬", "补给箱"),
            (5, 3, "节日", "补给箱"),
            (6, 0, "新春", "补给箱"),
            (6, 1, "宫殿", "补给箱"),
            (6, 2, "生肖", "补给箱"),
            (6, 3, "浪漫", "补给箱"),
            (7, 0, "花卉", "补给箱"),
            (7, 1, "复活节", "补给箱"),
            (7, 2, "三叶草", "补给箱"),
            (7, 3, "音乐", "补给箱"),
            (8, 0, "热带天堂", "补给箱"),
            (8, 1, "天境", "补给箱"),
            (8, 2, "外观", "补给箱"),
        ),
    ),
    crate_collect_patch("badger", "恭喜获得！", (51, 94, 122, 107), (0, 22, 176, 116)),
    crate_collect_patch("christmas", "圣诞快乐！", (37, 92, 137, 105), (0, 3, 176, 114)),
    crate_collect_patch("cosmetic", "恭喜获得！", (52, 92, 123, 105), (0, 0, 176, 114)),
    crate_collect_patch("easter", "恭喜获得！", (52, 92, 123, 105), (0, 0, 176, 114)),
    crate_collect_patch("gesture", "恭喜获得！", (51, 94, 122, 107), (0, 6, 176, 116)),
    crate_collect_patch("halloween", "万圣节快乐！", (37, 92, 137, 105), (0, 1, 176, 114)),
    crate_collect_patch("legendary", "恭喜获得！", (52, 77, 123, 90), (0, 0, 176, 99)),
    crate_collect_patch("lunar", "新春快乐！", (25, 94, 149, 107), (0, 0, 176, 116)),
    crate_collect_patch("rare", "恭喜获得！", (52, 77, 123, 90), (0, 3, 176, 99)),
    crate_collect_patch("st_patricks", "恭喜获得！", (52, 77, 123, 90), (0, 5, 176, 99)),
    crate_collect_patch("summer", "恭喜获得！", (52, 92, 123, 105), (0, 4, 176, 114)),
    crate_collect_patch("valentines", "情人节快乐！", (37, 77, 137, 90), (0, 5, 176, 99)),
    custom_ui_patch(
        "legacy_crate_opener/opening.png",
        (
            [EraseRule(box=(60, 94, 114, 103), colors=((135, 135, 135, 255),), fill=(105, 88, 74, 255))],
            [
                LabelRule(
                    text="开启中...",
                    box_1x=(57, 93, 116, 104),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=2,
                )
            ],
        ),
        preview_crop_1x=(52, 88, 124, 107),
    ),
    custom_ui_patch(
        "legacy_crate_opener/reroll_0.png",
        (
            [EraseRule(box=(60, 94, 114, 103), colors=((135, 135, 135, 255),), fill=(105, 88, 74, 255))],
            [
                LabelRule(
                    text="重抽",
                    box_1x=(57, 93, 116, 104),
                    color=(135, 135, 135, 255),
                    letter_spacing_2x=4,
                )
            ],
        ),
        preview_crop_1x=(52, 88, 124, 107),
    ),
    custom_ui_patch(
        "legacy_crate_opener/reroll_1.png",
        (
            [EraseRule(box=(60, 94, 114, 103), colors=(WHITE,), fill=(234, 160, 31, 255))],
            [LabelRule(text="重抽", box_1x=(57, 93, 116, 103), color=WHITE, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(52, 88, 124, 107),
    ),
    custom_ui_patch(
        "legacy_crate_opener/reroll_2.png",
        (
            [EraseRule(box=(60, 94, 114, 103), colors=(WHITE,), fill=(234, 160, 31, 255))],
            [LabelRule(text="重抽 (2)", box_1x=(57, 93, 116, 103), color=WHITE, letter_spacing_2x=2)],
        ),
        preview_crop_1x=(52, 88, 124, 107),
    ),
    custom_ui_patch(
        "legacy_crate_opener/reroll_3.png",
        (
            [EraseRule(box=(60, 94, 114, 103), colors=(WHITE,), fill=(234, 160, 31, 255))],
            [LabelRule(text="重抽 (3)", box_1x=(57, 93, 116, 103), color=WHITE, letter_spacing_2x=2)],
        ),
        preview_crop_1x=(52, 88, 124, 107),
    ),
    custom_ui_patch(
        "event_pass/event_pass.png",
        (
            [
                EraseRule(
                    box=(5, 7, 170, 41),
                    colors=(WHITE, (80, 69, 80, 255), (157, 195, 237, 255), (56, 54, 75, 255)),
                    fill=(22, 7, 21, 255),
                )
            ],
            [
                LabelRule(
                    text="活动通行证",
                    box_1x=(6, 8, 168, 17),
                    color=WHITE,
                    shadow_color=(80, 69, 80, 255),
                    align="left",
                ),
                LabelRule(
                    text="击败万圣节活动怪物即可",
                    box_1x=(6, 20, 168, 28),
                    color=(157, 195, 237, 255),
                    shadow_color=(56, 54, 75, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="获取经验并解锁丰厚奖励！",
                    box_1x=(6, 31, 168, 39),
                    color=(157, 195, 237, 255),
                    shadow_color=(56, 54, 75, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
            ],
        ),
        preview_crop_1x=(0, 3, 176, 110),
    ),
    custom_ui_patch(
        "purchase_collect_menu.png",
        (
            [EraseRule(box=(62, 6, 114, 16), colors=((130, 106, 76, 255),), fill=(240, 229, 197, 255))],
            [LabelRule(text="感谢支持！", box_1x=(60, 5, 116, 16), color=(130, 106, 76, 255))],
        ),
        preview_crop_1x=(0, 0, 176, 96),
    ),
    asset_patch(
        "assets/minecraft/textures/custom/ui/bundles/blizzard_wizard/nameplate.png",
        (
            [EraseRule(box=(0, 0, 87, 22), colors=(WHITE, (0, 0, 0, 128)), fill=(0, 0, 0, 0))],
            [
                LabelRule(text="暴雪法师", box_1x=(18, 0, 69, 10), color=WHITE),
                LabelRule(text="组合包", box_1x=(24, 12, 63, 22), color=WHITE),
            ],
        ),
        rects=(
            RectRule(box=(18, 0, 69, 10), fill=(0, 0, 0, 128), rounded=True),
            RectRule(box=(24, 12, 63, 22), fill=(0, 0, 0, 128), rounded=True),
        ),
        preview_crop_1x=(0, 0, 88, 23),
        check_bbox=False,
    ),
    asset_patch(
        "assets/minecraft/textures/custom/ui/bundles/steampunk_sailor/nameplate.png",
        (
            [EraseRule(box=(0, 0, 87, 22), colors=(WHITE, (0, 0, 0, 128)), fill=(0, 0, 0, 0))],
            [
                LabelRule(text="蒸汽朋克水手", box_1x=(8, 0, 79, 10), color=WHITE, letter_spacing_2x=1),
                LabelRule(text="组合包", box_1x=(24, 12, 63, 22), color=WHITE),
            ],
        ),
        rects=(
            RectRule(box=(8, 0, 79, 10), fill=(0, 0, 0, 128), rounded=True),
            RectRule(box=(24, 12, 63, 22), fill=(0, 0, 0, 128), rounded=True),
        ),
        preview_crop_1x=(0, 0, 88, 23),
        check_bbox=False,
    ),
    asset_patch(
        "assets/minecraft/textures/custom/ui/disable_shaders.png",
        (
            [],
            [
                LabelRule(
                    text="此功能与光影不兼容",
                    box_1x=(4, 20, 123, 31),
                    color=WHITE,
                    shadow_color=(63, 63, 63, 255),
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="请关闭光影后再试 :(",
                    box_1x=(4, 33, 123, 44),
                    color=WHITE,
                    shadow_color=(63, 63, 63, 255),
                    letter_spacing_2x=1,
                ),
            ],
        ),
        rects=(RectRule(box=(0, 0, 127, 63), fill=(0, 0, 0, 0)),),
        preview_crop_1x=(0, 0, 128, 64),
        check_bbox=False,
    ),
    # ======================== 18. Menus, Navigation, Settings & Realms (16) ========================
    custom_ui_patch(
        "orbit_menu.png",
        (
            [
                EraseRule(box=(20, 96, 82, 107), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(102, 26, 163, 35), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(102, 44, 163, 53), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(102, 62, 163, 71), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(102, 98, 163, 107), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
            ],
            [
                LabelRule(text="需要帮助？", box_1x=(18, 95, 84, 107), color=TEXT_GRAY_139),
                LabelRule(text="个人资料", box_1x=(100, 25, 165, 35), color=TEXT_GRAY_139),
                LabelRule(text="规则", box_1x=(100, 43, 165, 53), color=TEXT_GRAY_139, letter_spacing_2x=4),
                LabelRule(text="好友", box_1x=(100, 61, 165, 71), color=TEXT_GRAY_139, letter_spacing_2x=4),
                LabelRule(text="设置", box_1x=(100, 97, 165, 107), color=TEXT_GRAY_139, letter_spacing_2x=4),
            ],
        ),
        preview_crop_1x=(0, 11, 176, 126),
    ),
    custom_ui_patch(
        "ui_tutorial.png",
        (
            [
                EraseRule(
                    box=(12, 10, 144, 46),
                    colors=((217, 202, 195, 255), (248, 184, 155, 255), (14, 14, 14, 255)),
                    fill=(33, 33, 33, 255),
                ),
                EraseRule(
                    box=(12, 47, 91, 59),
                    colors=((217, 202, 195, 255), (248, 184, 155, 255), (14, 14, 14, 255)),
                    fill=(33, 33, 33, 255),
                ),
                EraseRule(
                    box=(31, 69, 125, 75),
                    colors=((89, 89, 89, 255), (86, 86, 86, 255), TEXT_DARK_85),
                    fill=(181, 181, 181, 255),
                ),
            ],
            [
                LabelRule(
                    text="开始冒险前，随时可",
                    box_1x=(16, 11, 140, 20),
                    color=(217, 202, 195, 255),
                    shadow_color=(14, 14, 14, 255),
                    align="left",
                ),
                LabelRule(
                    text="跟随任务栏上的箭头",
                    box_1x=(16, 23, 140, 32),
                    color=(217, 202, 195, 255),
                    shadow_color=(14, 14, 14, 255),
                    align="left",
                ),
                LabelRule(
                    text="指引你的前进方向！",
                    box_1x=(16, 36, 140, 45),
                    color=(217, 202, 195, 255),
                    shadow_color=(14, 14, 14, 255),
                    align="left",
                ),
                LabelRule(
                    text="留意此箭头：",
                    box_1x=(16, 48, 90, 57),
                    color=(248, 184, 155, 255),
                    shadow_color=(14, 14, 14, 255),
                    align="right",
                ),
                LabelRule(
                    text="按潜行键继续",
                    box_1x=(29, 68, 127, 76),
                    color=TEXT_DARK_85,
                    letter_spacing_2x=2,
                ),
            ],
        ),
        preview_crop_1x=(0, 0, 156, 91),
    ),
    custom_ui_patch(
        "mimic_inventory/background.png",
        (
            [EraseRule(box=(95, 5, 140, 14), colors=(TEXT_DARK,), fill=BG_LIGHT)],
            [LabelRule(text="合成", box_1x=(97, 5, 145, 14), color=TEXT_DARK, align="left")],
        ),
        preview_crop_1x=(0, 0, 203, 102),
    ),
    custom_ui_patch(
        "invsee/invsee.png",
        (
            [EraseRule(box=(5, 10, 60, 20), colors=(TEXT_DARK_85,), fill=BG_LIGHT)],
            [LabelRule(text="物品栏", box_1x=(6, 10, 70, 20), color=TEXT_DARK_85, align="left")],
        ),
        preview_crop_1x=(0, 6, 176, 144),
    ),
    custom_ui_patch(
        "invsee/enderchest.png",
        (
            [EraseRule(box=(5, 10, 68, 20), colors=(TEXT_DARK_85,), fill=BG_LIGHT)],
            [LabelRule(text="末影箱", box_1x=(6, 10, 70, 20), color=TEXT_DARK_85, align="left")],
        ),
        preview_crop_1x=(0, 6, 176, 144),
    ),
    custom_ui_patch(
        "gesture/favorites.png",
        (
            [EraseRule(box=(102, 25, 145, 35), colors=(TEXT_GRAY_139,), fill=BG_LIGHT)],
            [LabelRule(text="查看全部", box_1x=(100, 25, 147, 35), color=TEXT_GRAY_139)],
        ),
        preview_crop_1x=(0, 15, 176, 126),
    ),
    custom_ui_patch(
        "wardrobe_menu/scrap_menu.png",
        (
            [EraseRule(box=(6, 25, 114, 36), colors=((84, 84, 84, 255),), fill=BG_LIGHT_199)],
            [LabelRule(text="回收功能即将结束！", box_1x=(7, 25, 150, 36), color=(84, 84, 84, 255), align="left")],
        ),
        preview_crop_1x=(0, 19, 176, 126),
    ),
    custom_ui_patch(
        "settings/settings_1.png",
        (
            [EraseRule(box=(46, 26, 145, 127), colors=(WHITE,), fill=(61, 61, 61, 255))],
            [
                LabelRule(text="私聊消息", box_1x=(47, 27, 145, 36), color=WHITE, align="left"),
                LabelRule(text="领域邀请", box_1x=(47, 45, 145, 54), color=WHITE, align="left"),
                LabelRule(text="传送请求", box_1x=(47, 63, 145, 72), color=WHITE, align="left"),
                LabelRule(text="提及音效", box_1x=(47, 81, 145, 90), color=WHITE, align="left"),
                LabelRule(text="红宝石转账", box_1x=(47, 99, 145, 108), color=WHITE, align="left"),
                LabelRule(text="Discord 可见性", box_1x=(47, 117, 145, 126), color=WHITE, align="left"),
            ],
        ),
        preview_crop_1x=(0, 11, 176, 144),
    ),
    custom_ui_patch(
        "settings/settings_2.png",
        (
            [EraseRule(box=(46, 26, 146, 109), colors=(WHITE,), fill=(61, 61, 61, 255))],
            [
                LabelRule(text="好友申请", box_1x=(47, 27, 145, 36), color=WHITE, align="left"),
                LabelRule(text="好友传送", box_1x=(47, 45, 145, 54), color=WHITE, align="left"),
                LabelRule(text="广告显示", box_1x=(47, 63, 145, 72), color=WHITE, align="left"),
                LabelRule(text="喇叭显示", box_1x=(47, 81, 145, 90), color=WHITE, align="left"),
                LabelRule(text="丢弃物品确认", box_1x=(47, 99, 145, 108), color=WHITE, align="left"),
            ],
        ),
        preview_crop_1x=(0, 11, 176, 144),
    ),
    custom_ui_patch(
        "navigation/menu.png",
        card_label(
            "领域",
            (24, 28, 61, 38),
            (14, 28, 71, 38),
            outline=(36, 72, 122, 255),
            fill=(60, 141, 195, 255),
            around_only=True,
            inpaint=True,
            align="center",
            spacing=4,
        ),
        card_label(
            "开放世界",
            (14, 82, 70, 93),
            (12, 82, 73, 93),
            outline=(38, 94, 38, 255),
            fill=(89, 179, 71, 255),
            around_only=True,
            inpaint=True,
            align="center",
            spacing=1,
        ),
        card_label(
            "出生点",
            (84, 34, 117, 45),
            (86, 34, 125, 45),
            outline=(110, 38, 55, 255),
            fill=(191, 74, 74, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        card_label(
            "传送点",
            (84, 71, 117, 81),
            (86, 71, 125, 81),
            outline=(176, 94, 17, 255),
            fill=(234, 160, 31, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        card_label(
            "城镇",
            (84, 106, 118, 117),
            (86, 106, 125, 117),
            outline=(45, 45, 45, 255),
            fill=(99, 99, 99, 255),
            fg=(132, 132, 132, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        preview_crop_1x=(0, 15, 176, 144),
    ),
    custom_ui_patch(
        "navigation/menu_no_realm.png",
        card_label(
            "领域",
            (24, 28, 61, 38),
            (14, 28, 71, 38),
            outline=(36, 72, 122, 255),
            fill=(60, 141, 195, 255),
            around_only=True,
            inpaint=True,
            align="center",
            spacing=4,
        ),
        card_label(
            "开放世界",
            (14, 82, 70, 93),
            (12, 82, 73, 93),
            outline=(12, 19, 12, 255),
            fill=(50, 75, 47, 255),
            fg=(153, 153, 153, 255),
            around_only=True,
            inpaint=True,
            align="center",
            spacing=1,
        ),
        card_label(
            "出生点",
            (84, 34, 117, 45),
            (86, 34, 125, 45),
            outline=(27, 16, 17, 255),
            fill=(82, 51, 51, 255),
            fg=(153, 153, 153, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        card_label(
            "传送点",
            (84, 71, 117, 81),
            (86, 71, 125, 81),
            outline=(69, 45, 37, 255),
            fill=(95, 78, 52, 255),
            fg=(153, 153, 153, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        card_label(
            "城镇",
            (84, 106, 118, 117),
            (86, 106, 125, 117),
            outline=(45, 45, 45, 255),
            fill=(99, 99, 99, 255),
            fg=(132, 132, 132, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=2,
        ),
        preview_crop_1x=(0, 15, 176, 144),
    ),
    custom_ui_patch(
        "navigation/balloon_menu.png",
        card_label(
            "红色",
            (13, 51, 32, 61),
            (14, 51, 46, 61),
            outline=(110, 38, 55, 255),
            fill=(191, 74, 74, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=3,
        ),
        card_label(
            "黄色",
            (94, 51, 125, 61),
            (95, 51, 128, 61),
            outline=(144, 82, 24, 255),
            fill=(234, 160, 31, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=3,
        ),
        card_label(
            "蓝色",
            (13, 87, 35, 97),
            (14, 87, 46, 97),
            outline=(36, 72, 122, 255),
            fill=(60, 141, 195, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=3,
        ),
        card_label(
            "绿色",
            (94, 87, 125, 97),
            (95, 87, 128, 97),
            outline=(38, 94, 38, 255),
            fill=(89, 179, 71, 255),
            around_only=True,
            inpaint=True,
            align="left",
            spacing=3,
        ),
        preview_crop_1x=(0, 18, 176, 126),
    ),
    custom_ui_patch(
        "navigation/button_menu_main.png",
        (
            [
                EraseRule(box=(24, 30, 62, 45), colors=(WHITE, (38, 80, 111, 255)), fill=(64, 134, 185, 255)),
                EraseRule(box=(15, 84, 71, 99), colors=(WHITE, (113, 31, 31, 255)), fill=(188, 52, 52, 255)),
                EraseRule(box=(106, 32, 140, 47), colors=(WHITE, (50, 49, 120, 255)), fill=(84, 82, 200, 255)),
                EraseRule(box=(123, 68, 155, 83), colors=(WHITE, (125, 82, 14, 255)), fill=(208, 137, 23, 255)),
                EraseRule(box=(107, 105, 139, 120), colors=(WHITE, (67, 104, 28, 255)), fill=(112, 174, 47, 255)),
            ],
            [
                LabelRule(
                    text="领域菜单",
                    box_1x=(12, 31, 73, 44),
                    color=WHITE,
                    shadow_color=(38, 80, 111, 255),
                    shadow_offset_2x=(-2, 2),
                ),
                LabelRule(
                    text="冒险世界",
                    box_1x=(12, 85, 73, 98),
                    color=WHITE,
                    shadow_color=(113, 31, 31, 255),
                    shadow_offset_2x=(-2, 2),
                ),
                LabelRule(
                    text="起源群岛",
                    box_1x=(92, 33, 155, 46),
                    color=WHITE,
                    shadow_color=(50, 49, 120, 255),
                    shadow_offset_2x=(-2, 2),
                ),
                LabelRule(
                    text="传送点",
                    box_1x=(120, 69, 160, 82),
                    color=WHITE,
                    shadow_color=(125, 82, 14, 255),
                    shadow_offset_2x=(-2, 2),
                ),
                LabelRule(
                    text="城镇菜单",
                    box_1x=(92, 106, 155, 119),
                    color=WHITE,
                    shadow_color=(67, 104, 28, 255),
                    shadow_offset_2x=(-2, 2),
                ),
            ],
        ),
        preview_crop_1x=(4, 20, 172, 134),
    ),
    custom_ui_patch(
        "transport_realms_menu/button_home.png",
        card_label(
            "传送",
            (4, 6, 48, 15),
            (4, 5, 42, 16),
            outline=(44, 88, 150, 255),
            fill=(54, 142, 201, 255),
            around_only=True,
            inpaint=True,
            align="center",
            spacing=4,
        ),
        preview_crop_1x=(0, 0, 60, 22),
    ),
    custom_ui_patch(
        "transport_realms_menu/role_select.png",
        (
            [
                EraseRule(box=(28, 44, 75, 54), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(102, 44, 149, 54), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
            ],
            [
                LabelRule(text="常驻成员", box_1x=(26, 44, 77, 54), color=TEXT_GRAY_139),
                LabelRule(text="信任成员", box_1x=(100, 44, 151, 54), color=TEXT_GRAY_139),
            ],
        ),
        preview_crop_1x=(0, 18, 176, 72),
    ),
    custom_ui_patch(
        "menu_realms_roles.png",
        (
            [
                EraseRule(box=(64, 26, 111, 36), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(64, 44, 111, 54), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
                EraseRule(box=(64, 62, 111, 72), colors=(TEXT_GRAY_139,), fill=BG_LIGHT),
            ],
            [
                LabelRule(text="访客", box_1x=(62, 26, 113, 36), color=TEXT_GRAY_139, letter_spacing_2x=4),
                LabelRule(text="常驻成员", box_1x=(62, 44, 113, 54), color=TEXT_GRAY_139),
                LabelRule(text="信任成员", box_1x=(62, 62, 113, 72), color=TEXT_GRAY_139),
            ],
        ),
        preview_crop_1x=(0, 9, 176, 108),
    ),
    custom_ui_patch(
        "pets/detail.png",
        button((62, 24, 113, 39), "召唤", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((116, 24, 167, 39), "收起", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((62, 42, 113, 57), "待命", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((116, 42, 167, 57), "回窝", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((62, 60, 113, 75), "设窝", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((116, 60, 167, 75), "重命名", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=2),
        button((8, 78, 59, 93), "返回", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((62, 78, 113, 93), "皮肤", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        button((116, 78, 167, 93), "炫彩", fill=BG_LIGHT, fg=TEXT_GRAY_139, spacing=4),
        preview_crop_1x=(0, 6, 176, 108),
    ),
    custom_ui_patch(
        "boss_bar/krampus_title.png",
        (
            [EraseRule(box=(0, 0, 64, 13), colors=(WHITE, (29, 29, 29, 255)), fill=(0, 0, 0, 0))],
            [
                LabelRule(
                    text="坎卜斯",
                    box_1x=(0, 1, 64, 12),
                    color=WHITE,
                    shadow_color=(29, 29, 29, 255),
                    shadow_offset_2x=(2, 2),
                    bold_2x=True,
                    letter_spacing_2x=6,
                )
            ],
        ),
        preview_crop_1x=(0, 0, 65, 14),
        preserve_bbox_anchors=True,
    ),
    # ======================== 19. HUD Prompts & Realm Creation / Reset (16) ========================
    # Intentionally NOT patched (keep native pixel-art English badges crisp & proportional):
    # - custom_ui/rank_*.png (VIP/PRO/MVP/ELITE/ULTRA/MYTHIC/PLAYER)
    # - custom_ui/chat_tags/*.png & generated:block_tooltip copies (COMMON/RARE/EPIC/LEGENDARY/...)
    # - custom_ui/lore_*.png & generated:block_tooltip copies (PAINTABLE/PLACEABLE/CROP/FRAGMENT/RELIC/NOT OWNED)
    # - custom_ui/tooltip_tags/*.png (+12%..+50% BONUS, MOST POPULAR, TOP VALUE)
    # - custom_ui/role_*.png (OWNER/RESIDENT/TRUSTED/VISITOR)
    # - custom_ui/tag_*.png, title_chatroom.png, type_discord.png (AFK/PARTY/CHATROOM/STAFF)
    # These are authored at 2x resolution and rendered at half/quarter height (font_h=4..9),
    # where native pixel-art English plaques look vastly sharper and avoid empty colored wings.
    custom_ui_patch(
        "toasts.png",
        (
            [
                # Row 0 (y=0..31): full_inventory - "Not Enough Inventory Space!"
                EraseRule(
                    box=(4, 4, 155, 27),
                    colors=(WHITE,),
                    fill=(89, 26, 26, 255),
                ),
                # Row 1 (y=32..63): safety_box - "You have items to collect!" / "Use /collect to access"
                EraseRule(
                    box=(4, 36, 155, 59),
                    colors=(WHITE, (185, 185, 185, 255), (255, 198, 38, 255)),
                    fill=(54, 54, 54, 255),
                ),
                # Row 2 (y=64..95): crate_cycle - "Crates have cycled out!" / "Use /crates to view"
                EraseRule(
                    box=(4, 68, 155, 91),
                    colors=(WHITE, (185, 185, 185, 255), (255, 198, 38, 255)),
                    fill=(29, 69, 91, 255),
                ),
                # Row 3 (y=96..127): event_pass_level_up - "You have leveled up!" / "Claim rewards in /event"
                EraseRule(
                    box=(4, 100, 155, 123),
                    colors=(WHITE, (185, 185, 185, 255), (255, 198, 38, 255)),
                    fill=(160, 63, 44, 255),
                ),
                # Row 4 (y=128..159): experience_multiplier_start - "Double Event EXP Has Started!"
                EraseRule(
                    box=(4, 132, 155, 155),
                    colors=(WHITE,),
                    fill=(160, 63, 44, 255),
                ),
                # Row 5 (y=160..191): experience_multiplier_stop - "Double Event EXP Has Ended!"
                EraseRule(
                    box=(4, 164, 155, 187),
                    colors=(WHITE,),
                    fill=(160, 63, 44, 255),
                ),
            ],
            [
                # Row 0: full_inventory
                LabelRule(
                    text="背包空间不足！",
                    box_1x=(4, 4, 155, 27),
                    color=WHITE,
                    letter_spacing_2x=2,
                ),
                # Row 1: safety_box
                LabelRule(
                    text="你有物品待领取！",
                    box_1x=(9, 38, 154, 46),
                    color=WHITE,
                    align="left",
                    letter_spacing_2x=2,
                ),
                LabelRule(
                    text="",
                    box_1x=(9, 49, 154, 57),
                    color=(185, 185, 185, 255),
                    align="left",
                    letter_spacing_2x=2,
                    spans=(
                        ("使用 ", (185, 185, 185, 255)),
                        ("/collect", (255, 198, 38, 255)),
                        (" 查看", (185, 185, 185, 255)),
                    ),
                ),
                # Row 2: crate_cycle
                LabelRule(
                    text="补给箱已轮换！",
                    box_1x=(9, 70, 154, 78),
                    color=WHITE,
                    align="left",
                    letter_spacing_2x=2,
                ),
                LabelRule(
                    text="",
                    box_1x=(9, 81, 154, 89),
                    color=(185, 185, 185, 255),
                    align="left",
                    letter_spacing_2x=2,
                    spans=(
                        ("使用 ", (185, 185, 185, 255)),
                        ("/crates", (255, 198, 38, 255)),
                        (" 查看", (185, 185, 185, 255)),
                    ),
                ),
                # Row 3: event_pass_level_up
                LabelRule(
                    text="你已升级！",
                    box_1x=(9, 102, 154, 110),
                    color=WHITE,
                    align="left",
                    letter_spacing_2x=2,
                ),
                LabelRule(
                    text="",
                    box_1x=(9, 113, 154, 121),
                    color=(185, 185, 185, 255),
                    align="left",
                    letter_spacing_2x=2,
                    spans=(
                        ("前往 ", (185, 185, 185, 255)),
                        ("/event", (255, 198, 38, 255)),
                        (" 领取奖励", (185, 185, 185, 255)),
                    ),
                ),
                # Row 4: experience_multiplier_start
                LabelRule(
                    text="双倍活动经验已开启！",
                    box_1x=(4, 132, 155, 155),
                    color=WHITE,
                    letter_spacing_2x=2,
                ),
                # Row 5: experience_multiplier_stop
                LabelRule(
                    text="双倍活动经验已结束！",
                    box_1x=(4, 164, 155, 187),
                    color=WHITE,
                    letter_spacing_2x=2,
                ),
            ],
        ),
        preview_crop_1x=(0, 0, 160, 192),
    ),
    custom_ui_patch(
        "actionbar_setspawn.png",
        (
            [
                EraseRule(box=(2, 2, 109, 11), colors=((252, 252, 252, 255), TEXT_DARK_62), fill=(0, 0, 0, 128)),
                EraseRule(box=(14, 18, 97, 27), colors=((252, 252, 252, 255), TEXT_DARK_62), fill=(0, 0, 0, 128)),
            ],
            [
                LabelRule(
                    text="左键点击确认",
                    box_1x=(2, 2, 109, 11),
                    color=(252, 252, 252, 255),
                    shadow_color=TEXT_DARK_62,
                ),
                LabelRule(
                    text="按潜行键取消",
                    box_1x=(14, 18, 97, 27),
                    color=(252, 252, 252, 255),
                    shadow_color=TEXT_DARK_62,
                ),
            ],
        ),
        preview_crop_1x=(0, 0, 112, 30),
    ),
    custom_ui_patch(
        "need_help_text.png",
        (
            [
                EraseRule(
                    box=(8, 7, 143, 31),
                    colors=((254, 211, 119, 255), (217, 202, 195, 255), (16, 16, 16, 255)),
                    fill=(33, 33, 33, 255),
                )
            ],
            [
                LabelRule(
                    text="嗨，朋友，需要帮助吗？",
                    box_1x=(10, 8, 142, 17),
                    color=(254, 211, 119, 255),
                    shadow_color=(16, 16, 16, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
                LabelRule(
                    text="我们随时为你效劳！",
                    box_1x=(10, 21, 142, 30),
                    color=(217, 202, 195, 255),
                    shadow_color=(16, 16, 16, 255),
                    align="left",
                    letter_spacing_2x=1,
                ),
            ],
        ),
        preview_crop_1x=(0, 0, 152, 50),
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_cancel.png",
        (
            [EraseRule(box=(45, 5, 92, 15), colors=(WHITE,), fill=(0, 0, 0, 191))],
            [LabelRule(text="取消", box_1x=(45, 4, 92, 16), color=WHITE, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(0, 0, 97, 20),
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_confirm_text.png",
        (
            [
                EraseRule(box=(10, 5, 33, 15), colors=(WHITE,), fill=(0, 0, 0, 0)),
                EraseRule(box=(52, 5, 86, 15), colors=(WHITE,), fill=(0, 0, 0, 0)),
            ],
            [
                LabelRule(text="长按", box_1x=(11, 4, 32, 15), color=WHITE, align="right", letter_spacing_2x=1),
                LabelRule(text="选择", box_1x=(53, 4, 86, 15), color=WHITE, align="left", letter_spacing_2x=2),
            ],
        ),
        preview_crop_1x=(0, 0, 97, 20),
        preserve_bbox_anchors=True,
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_confirm_big_text.png",
        (
            [
                EraseRule(box=(28, 5, 51, 15), colors=(WHITE,), fill=(0, 0, 0, 0)),
                EraseRule(box=(70, 5, 106, 15), colors=(WHITE,), fill=(0, 0, 0, 0)),
            ],
            [
                LabelRule(text="长按", box_1x=(29, 4, 50, 15), color=WHITE, align="right", letter_spacing_2x=1),
                LabelRule(text="选择", box_1x=(71, 4, 105, 15), color=WHITE, align="left", letter_spacing_2x=2),
            ],
        ),
        preview_crop_1x=(20, 0, 116, 20),
        preserve_bbox_anchors=True,
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_created.png",
        (
            [EraseRule(box=(0, 0, 103, 11), colors=(WHITE,), fill=(0, 0, 0, 0))],
            [LabelRule(text="领域已创建", box_1x=(0, 0, 103, 10), color=WHITE, bold_2x=True, letter_spacing_2x=4)],
        ),
        preview_crop_1x=(0, 0, 104, 12),
        preserve_bbox_anchors=True,
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_traveling.png",
        (
            [EraseRule(box=(0, 0, 121, 11), colors=(WHITE,), fill=(0, 0, 0, 0))],
            [LabelRule(text="正在前往领域...", box_1x=(0, 0, 121, 10), color=WHITE, bold_2x=True, letter_spacing_2x=2)],
        ),
        preview_crop_1x=(0, 0, 122, 12),
        preserve_bbox_anchors=True,
    ),
    custom_ui_patch(
        "titles/realm_reset/realm_guide.png",
        (
            [
                EraseRule(
                    box=(10, 10, 190, 105),
                    colors=(WHITE, (162, 164, 169, 255)),
                    fill=(0, 0, 0, 209),
                ),
                EraseRule(box=(42, 113, 77, 126), colors=(WHITE,), fill=(0, 0, 0, 209)),
                EraseRule(box=(95, 113, 160, 126), colors=(WHITE,), fill=(0, 0, 0, 209)),
            ],
            [
                LabelRule(text="创建你的领域", box_1x=(12, 11, 188, 22), color=WHITE, bold_2x=True, letter_spacing_2x=3),
                LabelRule(
                    text="准备好开启你的冒险了吗？",
                    box_1x=(12, 33, 188, 42),
                    color=(162, 164, 169, 255),
                    align="left",
                ),
                LabelRule(
                    text="先选一处心仪的风景建造领域吧！",
                    box_1x=(12, 43, 188, 52),
                    color=(162, 164, 169, 255),
                    align="left",
                ),
                LabelRule(text="操作说明", box_1x=(12, 60, 188, 69), color=WHITE, align="left", bold_2x=True),
                LabelRule(
                    text="按 1-5 键可预览不同地貌风格，",
                    box_1x=(12, 73, 188, 82),
                    color=(162, 164, 169, 255),
                    align="left",
                ),
                LabelRule(
                    text="找到感觉像家的那一处后，",
                    box_1x=(12, 83, 188, 92),
                    color=(162, 164, 169, 255),
                    align="left",
                ),
                LabelRule(
                    text="长按 F 键即可选定！",
                    box_1x=(12, 93, 188, 102),
                    color=(162, 164, 169, 255),
                    align="left",
                ),
                LabelRule(text="按", box_1x=(44, 114, 75, 125), color=WHITE, align="right"),
                LabelRule(text="键继续", box_1x=(97, 114, 160, 125), color=WHITE, align="left"),
            ],
        ),
        preview_crop_1x=(0, 0, 200, 140),
    ),
    *(
        custom_ui_patch(
            f"titles/realm_reset/realm_select_{biome}.png",
            (
                [
                    EraseRule(
                        box=(4, 4, 130, 50),
                        colors=(WHITE, (162, 164, 169, 255)),
                        fill=(0, 0, 0, 191),
                    )
                ],
                [
                    LabelRule(
                        text=title,
                        box_1x=(6, 6, 128, 16),
                        color=WHITE,
                        align="left",
                        bold_2x=True,
                        letter_spacing_2x=3,
                    ),
                    LabelRule(
                        text=l1,
                        box_1x=(6, 21, 128, 29),
                        color=(162, 164, 169, 255),
                        align="left",
                        letter_spacing_2x=1,
                    ),
                    LabelRule(
                        text=l2,
                        box_1x=(6, 30, 128, 38),
                        color=(162, 164, 169, 255),
                        align="left",
                        letter_spacing_2x=1,
                    ),
                    LabelRule(
                        text=l3,
                        box_1x=(6, 39, 128, 47),
                        color=(162, 164, 169, 255),
                        align="left",
                        letter_spacing_2x=1,
                    ),
                ],
            ),
            preview_crop_1x=(0, 0, 135, 54),
        )
        for biome, title, l1, l2, l3 in (
            ("arctic", "极地地区", "冰封森林、皑皑雪原与", "奇峻冰川交织而成的", "凛冬世界！"),
            ("arid", "干旱地区", "沙丘连绵、旷野草原与", "岩石峡谷构成的", "荒漠风光！"),
            ("cold", "寒带地区", "云杉林海、红枫树林与", "崎岖群山相映的", "清冷山地！"),
            ("lush", "繁茂地区", "葱郁密林、开阔原野与", "巍峨山峦汇成的", "盎然之境！"),
            ("tropical", "热带地区", "茂密丛林、红树沼泽与", "温暖绿洲织就的", "南国风情！"),
        )
    ),
    custom_ui_patch(
        "realm_preset_select_hud/claim_preset.png",
        (
            [
                EraseRule(
                    box=(10, 3, 126, 13),
                    colors=(WHITE, (162, 164, 169, 255)),
                    fill=(64, 64, 64, 255),
                )
            ],
            [LabelRule(text="按住空格键领取", box_1x=(6, 2, 130, 14), color=WHITE, letter_spacing_2x=2)],
        ),
        preview_crop_1x=(0, 0, 136, 17),
    ),
    custom_ui_patch(
        "realm_preset_select_hud/create_realm.png",
        (
            [
                EraseRule(
                    box=(0, 0, 258, 43),
                    colors=(WHITE, (162, 164, 169, 255)),
                    fill=(0, 0, 0, 0),
                )
            ],
            [
                LabelRule(
                    text="创建你的领域",
                    box_1x=(0, 0, 258, 20),
                    color=WHITE,
                    bold_2x=True,
                    glyph_scale=2,
                    letter_spacing_2x=4,
                ),
                LabelRule(
                    text="按 F 键继续",
                    box_1x=(0, 29, 258, 43),
                    color=(162, 164, 169, 255),
                    letter_spacing_2x=3,
                ),
            ],
        ),
        preview_crop_1x=(0, 0, 259, 44),
        preserve_bbox_anchors=True,
    ),
)


class ZipMemberReader:
    """Keeps a single handle open to read members fast, including obfuscated local headers."""

    def __init__(self, zip_path: Path) -> None:
        self.zip_path = zip_path
        self._zf = zipfile.ZipFile(zip_path, "r")
        self._fh = open(zip_path, "rb")
        self._infos = {info.filename: info for info in self._zf.infolist()}

    def __enter__(self) -> "ZipMemberReader":
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        self.close()

    def close(self) -> None:
        self._fh.close()
        self._zf.close()

    def read(self, member_name: str) -> bytes:
        if member_name not in self._infos:
            raise KeyError(f"Member not found in {self.zip_path}: {member_name}")
        info = self._infos[member_name]
        self._fh.seek(info.header_offset)
        lfh = self._fh.read(30)
        if len(lfh) != 30:
            raise ValueError(f"Truncated local file header for {member_name}")
        sig, _, _, _, _, _, _, _, _, fn_len, ex_len = struct.unpack("<IHHHHHIIIHH", lfh)
        if sig != 0x04034B50:
            raise ValueError(f"Invalid local file header signature {sig:#x} for {member_name}")
        self._fh.seek(fn_len + ex_len, os.SEEK_CUR)
        raw = self._fh.read(info.compress_size)
        if info.compress_type == zipfile.ZIP_STORED:
            return raw
        if info.compress_type == zipfile.ZIP_DEFLATED:
            return zlib.decompress(raw, -15)
        raise ValueError(f"Unsupported zip compress_type {info.compress_type} for {member_name}")


def read_zip_member(zip_path: Path, member_name: str) -> bytes:
    """Read a member even when local file header filenames are blanked/obfuscated."""
    with ZipMemberReader(zip_path) as reader:
        return reader.read(member_name)


def find_origin_realms_pack(game_dir: Path) -> Path:
    pack_dir = game_dir / "downloads" / ORIGIN_REALMS_PACK_UUID
    if not pack_dir.is_dir():
        raise FileNotFoundError(
            f"Could not find cached Origin Realms downloads folder: {pack_dir}. "
            "Pass --rp <path-to-server-pack> explicitly."
        )
    candidates = [p for p in pack_dir.iterdir() if p.is_file() and p.stat().st_size > 100_000]
    if not candidates:
        raise FileNotFoundError(f"No cached pack files inside {pack_dir}")
    candidates.sort(key=lambda p: p.stat().st_mtime, reverse=True)
    return candidates[0]


def find_vanilla_unifont(mc_dir: Path) -> Optional[Path]:
    indexes_dir = mc_dir / "assets" / "indexes"
    objects_dir = mc_dir / "assets" / "objects"
    if not indexes_dir.is_dir() or not objects_dir.is_dir():
        return None
    index_files = sorted(
        indexes_dir.glob("*.json"),
        key=lambda p: (
            int(p.stem) if p.stem.isdigit() else -1,
            p.stat().st_mtime,
        ),
        reverse=True,
    )
    for idx_file in index_files:
        try:
            objects = json.loads(idx_file.read_text(encoding="utf-8")).get("objects", {})
        except Exception:
            continue
        entry = objects.get("minecraft/font/unifont.zip")
        if not entry:
            continue
        digest = entry.get("hash", "")
        if len(digest) >= 2:
            obj_path = objects_dir / digest[:2] / digest
            if obj_path.is_file():
                return obj_path
    return None


class UnifontRenderer:
    """Renders exact 16px bitmap glyphs from Minecraft's bundled unifont .hex."""

    def __init__(self, unifont_zip: Path, needed_chars: Iterable[str]) -> None:
        wanted = {f"{ord(ch):04X}" for ch in needed_chars if not ch.isspace()}
        self.glyphs: Dict[str, List[Tuple[int, int]]] = {}
        self.widths: Dict[str, int] = {}

        with zipfile.ZipFile(unifont_zip, "r") as zf:
            hex_names = [n for n in zf.namelist() if n.lower().endswith(".hex")]
            if not hex_names:
                raise ValueError(f"No .hex file found inside {unifont_zip}")
            with zf.open(hex_names[0], "r") as stream:
                for raw_line in stream:
                    line = raw_line.decode("ascii", errors="ignore").strip()
                    if not line or ":" not in line:
                        continue
                    code_hex, bitmap_hex = line.split(":", 1)
                    code_key = code_hex.upper().zfill(4)
                    if code_key not in wanted:
                        continue
                    ch = chr(int(code_key, 16))
                    pts, w = self._decode_hex(bitmap_hex)
                    self.glyphs[ch] = pts
                    self.widths[ch] = w
                    if len(self.glyphs) == len(wanted):
                        break

        missing = [ch for ch in sorted(set(needed_chars)) if not ch.isspace() and ch not in self.glyphs]
        if missing:
            raise ValueError(f"Missing Unifont glyphs for: {''.join(missing)}")

    @staticmethod
    def _decode_hex(bitmap_hex: str) -> Tuple[List[Tuple[int, int]], int]:
        n = len(bitmap_hex)
        if n == 32:
            cols = 8
        elif n == 64:
            cols = 16
        elif n == 96:
            cols = 24
        elif n == 128:
            cols = 32
        else:
            raise ValueError(f"Unexpected Unifont hex length {n}")
        row_chars = cols // 4
        pts: List[Tuple[int, int]] = []
        min_x = cols
        max_x = -1
        for y in range(16):
            row_val = int(bitmap_hex[y * row_chars : (y + 1) * row_chars], 16)
            for x in range(cols):
                if (row_val >> (cols - 1 - x)) & 1:
                    pts.append((x, y))
                    if x < min_x:
                        min_x = x
                    if x > max_x:
                        max_x = x
        if max_x < min_x:
            return [], cols // 2
        norm_pts = [(x - min_x, y) for (x, y) in pts]
        return norm_pts, (max_x - min_x + 1)

    def layout(self, text: str, letter_spacing: int, bold: bool) -> Tuple[List[Tuple[int, int]], int, int, int]:
        colored, w, min_y, max_y = self.layout_spans(((text, WHITE),), letter_spacing, bold)
        return [(x, y) for x, y, _ in colored], w, min_y, max_y

    def layout_spans(
        self,
        spans: Sequence[Tuple[str, RGBA]],
        letter_spacing: int,
        bold: bool,
    ) -> Tuple[List[Tuple[int, int, RGBA]], int, int, int]:
        flat: List[Tuple[str, RGBA]] = [
            (ch, color) for seg_text, color in spans for ch in seg_text
        ]
        all_pts: Dict[Tuple[int, int], RGBA] = {}
        cursor_x = 0
        for idx, (ch, color) in enumerate(flat):
            if ch == " ":
                cursor_x += 4
                continue
            pts = self.glyphs[ch]
            w = self.widths[ch]
            for x, y in pts:
                all_pts[(cursor_x + x, y)] = color
                if bold:
                    all_pts[(cursor_x + x + 1, y)] = color
            cursor_x += w + (1 if bold else 0)
            if idx + 1 < len(flat) and flat[idx + 1][0] != " ":
                # Tighter spacing between adjacent ASCII letters.
                if ord(ch) < 128 and ord(flat[idx + 1][0]) < 128:
                    cursor_x += min(letter_spacing, 2)
                else:
                    cursor_x += letter_spacing
        if not all_pts:
            return [], 0, 0, 0
        max_x = max(x for x, _ in all_pts)
        min_y = min(y for _, y in all_pts)
        max_y = max(y for _, y in all_pts)
        return [(x, y, c) for (x, y), c in sorted(all_pts.items())], max_x + 1, min_y, max_y


class TtfBitmapRenderer:
    """Optional fallback renderer using a TrueType/OpenType font thresholded to 1-bit."""

    def __init__(self, font_path: Path, size: int = 16, threshold: int = 128) -> None:
        self.font = ImageFont.truetype(str(font_path), size=size)
        self.threshold = threshold

    def layout(self, text: str, letter_spacing: int, bold: bool) -> Tuple[List[Tuple[int, int]], int, int, int]:
        colored, w, min_y, max_y = self.layout_spans(((text, WHITE),), letter_spacing, bold)
        return [(x, y) for x, y, _ in colored], w, min_y, max_y

    def layout_spans(
        self,
        spans: Sequence[Tuple[str, RGBA]],
        letter_spacing: int,
        bold: bool,
    ) -> Tuple[List[Tuple[int, int, RGBA]], int, int, int]:
        flat: List[Tuple[str, RGBA]] = [
            (ch, color) for seg_text, color in spans for ch in seg_text
        ]
        all_pts: Dict[Tuple[int, int], RGBA] = {}
        cursor_x = 0
        for idx, (ch, color) in enumerate(flat):
            if ch == " ":
                cursor_x += 4
                continue
            canvas = Image.new("L", (32, 32), 0)
            draw = ImageDraw.Draw(canvas)
            draw.text((2, 2), ch, fill=255, font=self.font)
            px = canvas.load()
            pts = [(x, y) for y in range(32) for x in range(32) if px[x, y] >= self.threshold]
            if not pts:
                cursor_x += 8
                continue
            min_x = min(x for x, _ in pts)
            max_x = max(x for x, _ in pts)
            for x, y in pts:
                all_pts[(cursor_x + (x - min_x), y - 2)] = color
                if bold:
                    all_pts[(cursor_x + (x - min_x) + 1, y - 2)] = color
            cursor_x += (max_x - min_x + 1) + (1 if bold else 0)
            if idx + 1 < len(flat) and flat[idx + 1][0] != " ":
                cursor_x += letter_spacing
        if not all_pts:
            return [], 0, 0, 0
        max_x = max(x for x, _ in all_pts)
        min_y = min(y for _, y in all_pts)
        max_y = max(y for _, y in all_pts)
        return [(x, y, c) for (x, y), c in sorted(all_pts.items())], max_x + 1, min_y, max_y


def outline_offsets(radius: int, shape: str) -> List[Tuple[int, int]]:
    if radius <= 0:
        return []
    offs: List[Tuple[int, int]] = []
    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            if dx == 0 and dy == 0:
                continue
            if shape == "cross" and abs(dx) + abs(dy) > radius:
                continue
            offs.append((dx, dy))
    return offs


def apply_erase(im: Image.Image, rule: EraseRule) -> None:
    px = im.load()
    w, h = im.size
    x0, y0, x1, y1 = rule.box
    targets = set(rule.colors)

    if rule.around_color is not None:
        core = {
            (x, y)
            for y in range(y0, y1 + 1)
            for x in range(x0, x1 + 1)
            if px[x, y] == rule.around_color
        }
        near_core = {
            (x + dx, y + dy)
            for (x, y) in core
            for dy in (-1, 0, 1)
            for dx in (-1, 0, 1)
        }
        erased = {
            (x, y)
            for y in range(y0, y1 + 1)
            for x in range(x0, x1 + 1)
            if (x, y) in core or ((x, y) in near_core and px[x, y] in targets)
        }
    else:
        erased = {
            (x, y)
            for y in range(y0, y1 + 1)
            for x in range(x0, x1 + 1)
            if px[x, y] in targets
        }

    if not erased:
        return

    if not rule.inpaint:
        for x, y in erased:
            px[x, y] = rule.fill
        return

    excluded = set(rule.inpaint_exclude)
    pending = set(erased)
    # Iteratively fill from 4-connected then 8-connected known neighboring colors.
    for _ in range(16):
        if not pending:
            break
        updates: Dict[Tuple[int, int], RGBA] = {}
        for x, y in pending:
            votes: Counter[RGBA] = Counter()
            for dx, dy in ((0, -1), (0, 1), (-1, 0), (1, 0)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and (nx, ny) not in pending:
                    c = px[nx, ny]
                    if c[3] > 0 and c not in excluded and c != rule.around_color:
                        votes[c] += 2
            for dx, dy in ((-1, -1), (1, -1), (-1, 1), (1, 1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and (nx, ny) not in pending:
                    c = px[nx, ny]
                    if c[3] > 0 and c not in excluded and c != rule.around_color:
                        votes[c] += 1
            if votes:
                updates[(x, y)] = votes.most_common(1)[0][0]
        if not updates:
            break
        for (x, y), c in updates.items():
            px[x, y] = c
            pending.remove((x, y))

    for x, y in pending:
        px[x, y] = rule.fill


def apply_rect(im: Image.Image, rule: RectRule) -> None:
    px = im.load()
    w, h = im.size
    x0, y0, x1, y1 = rule.box
    corners = {(x0, y0), (x1, y0), (x0, y1), (x1, y1)} if rule.rounded else set()
    for y in range(max(0, y0), min(h, y1 + 1)):
        for x in range(max(0, x0), min(w, x1 + 1)):
            if (x, y) in corners:
                continue
            px[x, y] = rule.fill


def apply_patch(
    raw_png: bytes,
    patch: TexturePatch,
    renderer: object,
) -> Tuple[Image.Image, Box, Box]:
    im = Image.open(io.BytesIO(raw_png)).convert("RGBA")
    orig_w, orig_h = im.size
    orig_bbox = im.getbbox()
    if orig_bbox is None:
        raise ValueError(f"Empty transparent texture: {patch.source}")

    for rule in patch.erases:
        apply_erase(im, rule)
    for rect in patch.rects:
        apply_rect(im, rect)

    s = patch.scale
    out = im.resize((orig_w * s, orig_h * s), resample=Image.Resampling.NEAREST)
    out_px = out.load()
    out_w, out_h = out.size

    for label in patch.labels:
        spans = label.spans if label.spans else ((label.text, label.color),)
        raw_pts, raw_w, raw_min_y, raw_max_y = renderer.layout_spans(
            spans, label.letter_spacing_2x, label.bold_2x
        )
        if not raw_pts:
            continue
        gs = max(1, label.glyph_scale)
        if gs == 1:
            pts = raw_pts
            text_w = raw_w
            min_y, max_y = raw_min_y, raw_max_y
        else:
            pts = [
                (x * gs + gx, y * gs + gy, c)
                for (x, y, c) in raw_pts
                for gy in range(gs)
                for gx in range(gs)
            ]
            text_w = raw_w * gs
            min_y = raw_min_y * gs
            max_y = (raw_max_y + 1) * gs - 1

        text_h = max_y - min_y + 1
        bx0, by0, bx1, by1 = label.box_1x
        rx0, ry0 = bx0 * s, by0 * s
        rx1, ry1 = (bx1 + 1) * s - 1, (by1 + 1) * s - 1
        box_w = rx1 - rx0 + 1
        box_h = ry1 - ry0 + 1

        if label.align == "left":
            ox = rx0
        elif label.align == "right":
            ox = rx1 - text_w + 1
        else:
            ox = rx0 + (box_w - text_w) // 2

        if label.valign == "top":
            oy = ry0 - min_y
        else:
            oy = ry0 + (box_h - text_h) // 2 - min_y

        ox += label.offset_2x[0]
        oy += label.offset_2x[1]

        if (
            label.divider_y_1x is not None
            and label.divider_end_x_1x is not None
            and label.divider_color is not None
        ):
            div_start = ox + text_w + label.divider_gap_2x
            div_end = (label.divider_end_x_1x + 1) * s - 1
            dy0 = label.divider_y_1x * s
            for dy in range(dy0, dy0 + s):
                if 0 <= dy < out_h:
                    for dx in range(max(0, div_start), min(out_w, div_end + 1)):
                        out_px[dx, dy] = label.divider_color

        if label.outline_color is not None and label.outline_radius_2x > 0:
            offs = outline_offsets(label.outline_radius_2x, label.outline_shape)
            for x, y, _ in pts:
                gx, gy = ox + x, oy + y
                for dx, dy in offs:
                    tx, ty = gx + dx, gy + dy
                    if 0 <= tx < out_w and 0 <= ty < out_h:
                        out_px[tx, ty] = label.outline_color

        if label.shadow_color is not None:
            sdx, sdy = label.shadow_offset_2x
            for x, y, _ in pts:
                tx, ty = ox + x + sdx, oy + y + sdy
                if 0 <= tx < out_w and 0 <= ty < out_h:
                    out_px[tx, ty] = label.shadow_color

        for x, y, c in pts:
            tx, ty = ox + x, oy + y
            if 0 <= tx < out_w and 0 <= ty < out_h:
                out_px[tx, ty] = c

    expected_bbox = tuple(v * s for v in orig_bbox)
    if patch.preserve_bbox_anchors:
        # Invisible alpha=1 anchor pixels (1/255 = 0.0039 < 0.01, discarded by both vanilla
        # and Origin Realms shaders) keep BitmapProvider glyph advance width exact.
        anchor: RGBA = (0, 0, 0, 1)
        ex0, ey0, ex1, ey1 = expected_bbox
        cur = out.getbbox()
        if cur is None or cur[0] > ex0 or cur[1] > ey0:
            if out_px[ex0, ey0][3] == 0:
                out_px[ex0, ey0] = anchor
        if cur is None or cur[2] < ex1 or cur[3] < ey1:
            if out_px[ex1 - 1, ey1 - 1][3] == 0:
                out_px[ex1 - 1, ey1 - 1] = anchor

    new_bbox = out.getbbox()
    if patch.check_bbox and new_bbox != expected_bbox:
        raise RuntimeError(
            f"Glyph bbox drift on {patch.source}: expected {expected_bbox}, got {new_bbox}. "
            "Check anchor dots / text bounds so Minecraft BitmapProvider advance stays identical."
        )
    return out, orig_bbox, new_bbox or expected_bbox


def mirror_raised_variant(
    orig_base_raw: bytes,
    orig_raised_raw: bytes,
    patched_img: Image.Image,
    scale: int,
    check_bbox: bool,
    raised_path: str,
) -> Image.Image:
    """Mirror a patched 2x base menu onto its generated raised_fonts Anvil variant,
    preserving any transparent Anvil input cutout pixels verbatim."""
    base_im = Image.open(io.BytesIO(orig_base_raw)).convert("RGBA")
    raised_im = Image.open(io.BytesIO(orig_raised_raw)).convert("RGBA")
    if base_im.size != raised_im.size:
        raise ValueError(f"Size mismatch for raised variant {raised_path}: {base_im.size} vs {raised_im.size}")
    w, h = base_im.size
    bp = base_im.load()
    rp = raised_im.load()
    out = patched_img.copy()
    op = out.load()
    for y in range(h):
        for x in range(w):
            c = rp[x, y]
            if c != bp[x, y]:
                oy0, ox0 = y * scale, x * scale
                for dy in range(scale):
                    for dx in range(scale):
                        op[ox0 + dx, oy0 + dy] = c
    orig_bbox = raised_im.getbbox()
    if check_bbox and orig_bbox is not None:
        expected = tuple(v * scale for v in orig_bbox)
        actual = out.getbbox()
        if actual != expected:
            raise RuntimeError(
                f"Raised-font bbox drift on {raised_path}: expected {expected}, got {actual}"
            )
    return out


def collect_all_chars(patches: Sequence[TexturePatch]) -> str:
    parts: List[str] = []
    for p in patches:
        for label in p.labels:
            if label.spans:
                parts.extend(seg_text for seg_text, _ in label.spans)
            else:
                parts.append(label.text)
    return "".join(parts)


def save_preview_sheets(
    items: Sequence[Tuple[TexturePatch, Image.Image]],
    sheet_dir: Path,
    per_sheet: int = 16,
) -> None:
    sheet_dir.mkdir(parents=True, exist_ok=True)
    cols = 4
    cell_w, cell_h = 368, 352
    max_w, max_h = cell_w - 8, cell_h - 24
    for s_idx in range(0, len(items), per_sheet):
        chunk = items[s_idx : s_idx + per_sheet]
        rows = (len(chunk) + cols - 1) // cols
        canvas = Image.new("RGBA", (cols * cell_w, rows * cell_h), (28, 30, 36, 255))
        draw = ImageDraw.Draw(canvas)
        for i, (patch, img) in enumerate(chunk):
            cx0, cy0, cx1, cy1 = patch.preview_crop_1x
            s = patch.scale
            crop = img.crop((cx0 * s, cy0 * s, min(img.width, cx1 * s), min(img.height, cy1 * s)))
            if crop.width <= 180 and crop.height <= 120:
                crop = crop.resize((crop.width * 2, crop.height * 2), resample=Image.Resampling.NEAREST)
            if crop.width > max_w or crop.height > max_h:
                ratio = min(max_w / max(1, crop.width), max_h / max(1, crop.height))
                crop = crop.resize(
                    (max(1, int(crop.width * ratio)), max(1, int(crop.height * ratio))),
                    resample=Image.Resampling.NEAREST,
                )
            r, c = divmod(i, cols)
            bx, by = c * cell_w, r * cell_h
            draw.rectangle([bx, by, bx + cell_w - 1, by + 18], fill=(45, 48, 58, 255))
            rel = (
                patch.source.replace("assets/minecraft/textures/custom_ui/menus/", "m/")
                .replace("assets/minecraft/textures/custom_ui/", "")
                .replace("assets/minecraft/textures/custom/ui/", "c/")
                .replace("assets/generated/textures/block_tooltip/custom_ui/", "gen/")
                .replace("background", "bg")
                .replace(".png", "")
            )
            draw.text((bx + 6, by + 4), f"{s_idx + i + 1}: {rel[:46]}", fill=(255, 240, 150, 255))
            px_x = bx + max(4, (cell_w - crop.width) // 2)
            px_y = by + 20 + max(4, (cell_h - 22 - crop.height) // 2)
            canvas.alpha_composite(crop, (px_x, px_y))
        out_path = sheet_dir / f"verified_sheet_{s_idx // per_sheet + 1}.png"
        canvas.save(out_path, format="PNG")
        print(f"Preview sheet saved: {out_path}")


def main() -> int:
    parser = argparse.ArgumentParser(description="Build 2x Origin Realms Chinese UI resource pack.")
    parser.add_argument("--rp", type=Path, default=None, help="Path to cached Origin Realms server resource pack.")
    parser.add_argument("--mc-dir", type=Path, default=DEFAULT_MC_DIR, help="Base .minecraft directory.")
    parser.add_argument("--game-dir", type=Path, default=DEFAULT_GAME_DIR, help="Isolated Fabric game directory.")
    parser.add_argument("--unifont", type=Path, default=None, help="Path to Minecraft unifont.zip.")
    parser.add_argument("--ttf", type=Path, default=None, help="Optional TTF/TTC fallback font path.")
    parser.add_argument("--ttf-size", type=int, default=16, help="Font pixel size when using --ttf.")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUTPUT, help="Output resource pack .zip path.")
    parser.add_argument("--preview-dir", type=Path, default=None, help="Optional folder to save individual cropped PNG previews.")
    parser.add_argument("--preview-sheets", type=Path, default=None, help="Optional folder to save 4x4 contact sheets.")
    parser.add_argument(
        "--outline-radius",
        type=int,
        default=None,
        help="Override card text outline radius (in 2x pixels, default 1).",
    )
    args = parser.parse_args()

    rp_path = args.rp if args.rp is not None else find_origin_realms_pack(args.game_dir)
    if not rp_path.is_file():
        raise FileNotFoundError(f"Server resource pack not found: {rp_path}")

    patches = PATCHES
    # Ensure no duplicate target paths.
    seen_sources = set()
    for p in patches:
        if p.source in seen_sources:
            raise ValueError(f"Duplicate patch target: {p.source}")
        seen_sources.add(p.source)

    if args.outline_radius is not None:
        updated = []
        for p in patches:
            new_labels = tuple(
                LabelRule(
                    **{
                        **lbl.__dict__,
                        "outline_radius_2x": args.outline_radius if lbl.outline_color else 0,
                    }
                )
                for lbl in p.labels
            )
            updated.append(TexturePatch(**{**p.__dict__, "labels": new_labels}))
        patches = tuple(updated)

    needed = collect_all_chars(patches)
    if args.ttf is not None:
        renderer: object = TtfBitmapRenderer(args.ttf, size=args.ttf_size)
        font_desc = f"TTF:{args.ttf} ({args.ttf_size}px)"
    else:
        unifont_path = args.unifont if args.unifont is not None else find_vanilla_unifont(args.mc_dir)
        if unifont_path is None or not unifont_path.is_file():
            raise FileNotFoundError(
                "Could not find cached Minecraft unifont.zip under assets/objects. "
                "Pass --unifont <path> or --ttf <path>."
            )
        renderer = UnifontRenderer(unifont_path, needed)
        font_desc = f"Unifont:{unifont_path.name}"

    print(f"Source RP : {rp_path}")
    print(f"Font      : {font_desc}")
    print(f"Textures  : {len(patches)}")
    print(f"Output    : {args.out}")

    args.out.parent.mkdir(parents=True, exist_ok=True)
    if args.preview_dir is not None:
        args.preview_dir.mkdir(parents=True, exist_ok=True)

    rendered_items: List[Tuple[TexturePatch, Image.Image]] = []
    with (
        ZipMemberReader(rp_path) as rp_reader,
        zipfile.ZipFile(args.out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as out_zip,
    ):
        meta_bytes = json.dumps(PACK_MCMETA, ensure_ascii=False, indent=2).encode("utf-8")
        out_zip.writestr("pack.mcmeta", meta_bytes)
        icon_bytes = build_pack_icon_bytes(DEFAULT_ICON_SRC)
        if icon_bytes is not None:
            out_zip.writestr("pack.png", icon_bytes)
        lang_bytes = json.dumps(ZH_CN_LANG, ensure_ascii=False, indent=2).encode("utf-8")
        out_zip.writestr("assets/minecraft/lang/zh_cn.json", lang_bytes)

        # Index generated raised_fonts Anvil variants mirroring assets/minecraft/textures/...
        raised_by_base: Dict[str, List[str]] = {}
        for member in sorted(rp_reader._infos):
            if member.startswith("assets/generated/textures/raised_fonts/") and member.endswith(".png"):
                parts = member.split("/", 6)
                if len(parts) == 7 and parts[5] == "minecraft":
                    base_key = f"assets/minecraft/textures/{parts[6]}"
                    raised_by_base.setdefault(base_key, []).append(member)

        written_pngs = 0
        mirrored_raised = 0
        for patch in patches:
            raw = rp_reader.read(patch.source)
            img, orig_bbox, new_bbox = apply_patch(raw, patch, renderer)
            buf = io.BytesIO()
            img.save(buf, format="PNG", optimize=True)
            png_bytes = buf.getvalue()
            out_zip.writestr(patch.source, png_bytes)
            written_pngs += 1
            rendered_items.append((patch, img))

            for raised_path in raised_by_base.get(patch.source, ()):
                raised_raw = rp_reader.read(raised_path)
                raised_img = mirror_raised_variant(
                    raw, raised_raw, img, patch.scale, patch.check_bbox, raised_path
                )
                rbuf = io.BytesIO()
                raised_img.save(rbuf, format="PNG", optimize=True)
                out_zip.writestr(raised_path, rbuf.getvalue())
                written_pngs += 1
                mirrored_raised += 1

            if args.preview_dir is not None:
                cx0, cy0, cx1, cy1 = patch.preview_crop_1x
                s = patch.scale
                crop = img.crop((cx0 * s, cy0 * s, cx1 * s, cy1 * s))
                crop_vis = crop.resize((crop.width * 2, crop.height * 2), resample=Image.Resampling.NEAREST)
                bg = Image.new("RGBA", crop_vis.size, (32, 34, 40, 255))
                bg.alpha_composite(crop_vis)
                name = patch.preview_name or Path(patch.source).stem
                bg.save(args.preview_dir / f"{name}.png", format="PNG")

    if args.preview_sheets is not None:
        save_preview_sheets(rendered_items, args.preview_sheets)

    print(
        f"Pack written: {args.out} ({args.out.stat().st_size} bytes, "
        f"{written_pngs} PNGs [{len(patches)} base + {mirrored_raised} raised_fonts], all 2x bbox checks passed)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
