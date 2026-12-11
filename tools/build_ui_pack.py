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
        "description": "§aLingua Franca §7· 起源领域 UI 汉化\n§82x 高清界面贴图 (v0.0.3-beta)",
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
    "subtitles.originrealms.boss_music.bandit_intro": " ",
    "subtitles.originrealms.boss_music.music_1": " ",
    "subtitles.originrealms.boss_music.music_2": " ",
    "subtitles.originrealms.boss_music.music_transition": " ",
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
class LabelRule:
    """Render crisp 1-bit Chinese text onto the upscaled image."""

    text: str
    box_1x: Box
    color: RGBA
    align: str = "center"  # "center" | "left"
    valign: str = "center"  # "center" | "top"
    offset_2x: Tuple[int, int] = (0, 0)
    outline_color: Optional[RGBA] = None
    outline_radius_2x: int = 0
    outline_shape: str = "square"  # "square" (8-conn) | "cross" (4-conn)
    shadow_color: Optional[RGBA] = None
    shadow_offset_2x: Tuple[int, int] = (2, 2)
    letter_spacing_2x: int = 2
    bold_2x: bool = False
    divider_y_1x: Optional[int] = None
    divider_end_x_1x: Optional[int] = None
    divider_color: Optional[RGBA] = None
    divider_gap_2x: int = 8


@dataclass(frozen=True)
class TexturePatch:
    source: str
    scale: int = 2
    erases: Tuple[EraseRule, ...] = field(default_factory=tuple)
    labels: Tuple[LabelRule, ...] = field(default_factory=tuple)
    preview_name: str = ""
    preview_crop_1x: Box = (0, 12, 176, 172)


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
    preview_crop_1x: Box = (0, 0, 176, 128),
    preview_name: str = "",
) -> TexturePatch:
    erases: List[EraseRule] = []
    labels: List[LabelRule] = []
    for e_list, l_list in items:
        erases.extend(e_list)
        labels.extend(l_list)
    pname = preview_name or source.split("textures/")[-1].replace("/", "_").replace(".png", "")
    return TexturePatch(
        source=source,
        erases=tuple(erases),
        labels=tuple(labels),
        preview_name=pname,
        preview_crop_1x=preview_crop_1x,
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
    rx = 133 if has_coin else 151
    return (
        [
            EraseRule(
                box=(25, 20 + dy, rx - 1, 36 + dy),
                colors=(TOPBAR_TEXT_GRAY, WHITE, BLACK, TOPBAR_SHADOW_DARK),
                fill=TOPBAR_BG,
            )
        ],
        [
            LabelRule(
                text=text,
                box_1x=(24, 18 + dy, rx, 38 + dy),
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
        topbar("公开领域"),
        left_label("精选领域", (8, 46, 92, 54), bg=BG_MID_166),
        left_label("公开领域", (7, 85, 76, 93), bg=BG_LIGHT),
    ),
    # ======================== 3. Profile, Settings & Utility (14) ========================
    menu_patch(
        "profile/homes/background.png",
        modal_title("我的家", 59, 70),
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
        button((9, 146, 167, 161), "代币", spacing=4),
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
)


def read_zip_member(zip_path: Path, member_name: str) -> bytes:
    """Read a member even when local file header filenames are blanked/obfuscated."""
    with zipfile.ZipFile(zip_path, "r") as zf:
        info = zf.getinfo(member_name)
        try:
            return zf.read(info)
        except zipfile.BadZipFile:
            pass

    with open(zip_path, "rb") as f:
        f.seek(info.header_offset)
        lfh = f.read(30)
        if len(lfh) != 30:
            raise ValueError(f"Truncated local file header for {member_name}")
        sig, _, _, _, _, _, _, _, _, fn_len, ex_len = struct.unpack("<IHHHHHIIIHH", lfh)
        if sig != 0x04034B50:
            raise ValueError(f"Invalid local file header signature {sig:#x} for {member_name}")
        f.seek(fn_len + ex_len, os.SEEK_CUR)
        raw = f.read(info.compress_size)

    if info.compress_type == zipfile.ZIP_STORED:
        return raw
    if info.compress_type == zipfile.ZIP_DEFLATED:
        return zlib.decompress(raw, -15)
    raise ValueError(f"Unsupported zip compress_type {info.compress_type} for {member_name}")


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
        all_pts: set[Tuple[int, int]] = set()
        cursor_x = 0
        for idx, ch in enumerate(text):
            if ch == " ":
                cursor_x += 4
                continue
            pts = self.glyphs[ch]
            w = self.widths[ch]
            for x, y in pts:
                all_pts.add((cursor_x + x, y))
                if bold:
                    all_pts.add((cursor_x + x + 1, y))
            cursor_x += w + (1 if bold else 0)
            if idx + 1 < len(text) and text[idx + 1] != " ":
                # Tighter spacing between adjacent ASCII letters.
                if ord(ch) < 128 and ord(text[idx + 1]) < 128:
                    cursor_x += min(letter_spacing, 2)
                else:
                    cursor_x += letter_spacing
        if not all_pts:
            return [], 0, 0, 0
        max_x = max(x for x, _ in all_pts)
        min_y = min(y for _, y in all_pts)
        max_y = max(y for _, y in all_pts)
        return sorted(all_pts), max_x + 1, min_y, max_y


class TtfBitmapRenderer:
    """Optional fallback renderer using a TrueType/OpenType font thresholded to 1-bit."""

    def __init__(self, font_path: Path, size: int = 16, threshold: int = 128) -> None:
        self.font = ImageFont.truetype(str(font_path), size=size)
        self.threshold = threshold

    def layout(self, text: str, letter_spacing: int, bold: bool) -> Tuple[List[Tuple[int, int]], int, int, int]:
        all_pts: set[Tuple[int, int]] = set()
        cursor_x = 0
        for idx, ch in enumerate(text):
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
                all_pts.add((cursor_x + (x - min_x), y - 2))
                if bold:
                    all_pts.add((cursor_x + (x - min_x) + 1, y - 2))
            cursor_x += (max_x - min_x + 1) + (1 if bold else 0)
            if idx + 1 < len(text) and text[idx + 1] != " ":
                cursor_x += letter_spacing
        if not all_pts:
            return [], 0, 0, 0
        max_x = max(x for x, _ in all_pts)
        min_y = min(y for _, y in all_pts)
        max_y = max(y for _, y in all_pts)
        return sorted(all_pts), max_x + 1, min_y, max_y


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

    s = patch.scale
    out = im.resize((orig_w * s, orig_h * s), resample=Image.Resampling.NEAREST)
    out_px = out.load()
    out_w, out_h = out.size

    for label in patch.labels:
        pts, text_w, min_y, max_y = renderer.layout(
            label.text, label.letter_spacing_2x, label.bold_2x
        )
        if not pts:
            continue
        text_h = max_y - min_y + 1
        bx0, by0, bx1, by1 = label.box_1x
        rx0, ry0 = bx0 * s, by0 * s
        rx1, ry1 = (bx1 + 1) * s - 1, (by1 + 1) * s - 1
        box_w = rx1 - rx0 + 1
        box_h = ry1 - ry0 + 1

        if label.align == "left":
            ox = rx0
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
            for x, y in pts:
                gx, gy = ox + x, oy + y
                for dx, dy in offs:
                    tx, ty = gx + dx, gy + dy
                    if 0 <= tx < out_w and 0 <= ty < out_h:
                        out_px[tx, ty] = label.outline_color

        if label.shadow_color is not None:
            sdx, sdy = label.shadow_offset_2x
            for x, y in pts:
                tx, ty = ox + x + sdx, oy + y + sdy
                if 0 <= tx < out_w and 0 <= ty < out_h:
                    out_px[tx, ty] = label.shadow_color

        for x, y in pts:
            tx, ty = ox + x, oy + y
            if 0 <= tx < out_w and 0 <= ty < out_h:
                out_px[tx, ty] = label.color

    new_bbox = out.getbbox()
    expected_bbox = tuple(v * s for v in orig_bbox)
    if new_bbox != expected_bbox:
        raise RuntimeError(
            f"Glyph bbox drift on {patch.source}: expected {expected_bbox}, got {new_bbox}. "
            "Check anchor dots / text bounds so Minecraft BitmapProvider advance stays identical."
        )
    return out, orig_bbox, new_bbox


def collect_all_chars(patches: Sequence[TexturePatch]) -> str:
    return "".join(label.text for p in patches for label in p.labels)


def save_preview_sheets(
    items: Sequence[Tuple[TexturePatch, Image.Image]],
    sheet_dir: Path,
    per_sheet: int = 16,
) -> None:
    sheet_dir.mkdir(parents=True, exist_ok=True)
    cols = 4
    cell_w, cell_h = 368, 352
    for s_idx in range(0, len(items), per_sheet):
        chunk = items[s_idx : s_idx + per_sheet]
        rows = (len(chunk) + cols - 1) // cols
        canvas = Image.new("RGBA", (cols * cell_w, rows * cell_h), (28, 30, 36, 255))
        draw = ImageDraw.Draw(canvas)
        for i, (patch, img) in enumerate(chunk):
            cx0, cy0, cx1, cy1 = patch.preview_crop_1x
            s = patch.scale
            crop = img.crop((cx0 * s, cy0 * s, cx1 * s, cy1 * s))
            if crop.width <= 180 and crop.height <= 120:
                crop = crop.resize((crop.width * 2, crop.height * 2), resample=Image.Resampling.NEAREST)
            r, c = divmod(i, cols)
            bx, by = c * cell_w, r * cell_h
            draw.rectangle([bx, by, bx + cell_w - 1, by + 18], fill=(45, 48, 58, 255))
            rel = patch.source.split("custom_ui/menus/")[-1].replace("background", "bg").replace(".png", "")
            draw.text((bx + 6, by + 4), f"{s_idx + i + 1}: {rel}", fill=(255, 240, 150, 255))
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
    with zipfile.ZipFile(args.out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as out_zip:
        meta_bytes = json.dumps(PACK_MCMETA, ensure_ascii=False, indent=2).encode("utf-8")
        out_zip.writestr("pack.mcmeta", meta_bytes)
        icon_bytes = build_pack_icon_bytes(DEFAULT_ICON_SRC)
        if icon_bytes is not None:
            out_zip.writestr("pack.png", icon_bytes)
        lang_bytes = json.dumps(ZH_CN_LANG, ensure_ascii=False, indent=2).encode("utf-8")
        out_zip.writestr("assets/minecraft/lang/zh_cn.json", lang_bytes)

        for patch in patches:
            raw = read_zip_member(rp_path, patch.source)
            img, orig_bbox, new_bbox = apply_patch(raw, patch, renderer)
            buf = io.BytesIO()
            img.save(buf, format="PNG", optimize=True)
            png_bytes = buf.getvalue()
            out_zip.writestr(patch.source, png_bytes)
            rendered_items.append((patch, img))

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

    print(f"Pack written: {args.out} ({args.out.stat().st_size} bytes, {len(patches)} PNGs, all 2x bbox checks passed)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
