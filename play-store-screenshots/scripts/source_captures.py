"""Shared source-capture paths and content hashes. No Git history is needed."""
from __future__ import annotations

import hashlib
import json
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PROJECT = ROOT / "play-store-screenshots"
MANIFEST = PROJECT / "public/screenshots/source-capture.json"
SOURCE_SCHEMA_VERSION = 2
VARIANT = "playDebug"
PACKAGE = "com.poyka.ripdpi"
LOCALES = ("en", "ru", "es", "de", "fr", "fa", "zh-CN")
FRAME_SIZE = (1080, 1800)
DENSITY_DPI = 360
STATUS_BAR = "Native Android status bar: current time and actual service/network indicators"
SCREENS = {
    "home": ("home", "home-light"),
    "diagnostics": ("diagnostics", "diagnostics"),
    "relay": ("mode_editor", "relay"),
    "dns-settings": ("dns_settings", "dns-settings"),
    "strategies": ("strategy_config", "strategies"),
    "backup": ("backup_restore", "backup"),
}
ANDROID_LIBRARIES = "external/android-libraries"
INPUT_PATHS = ("app/src/main", "app/src/debug", "app/src/play", "core")


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write_source_manifest(metadata: dict) -> None:
    MANIFEST.write_text(json.dumps(metadata, ensure_ascii=False, indent=1) + "\n")


def input_hashes(root: Path = ROOT) -> dict[str, str]:
    def files(repo: Path, *paths: str) -> set[str]:
        result = subprocess.run(
            ["git", "ls-files", "--cached", "--others", "--exclude-standard", "-z", "--", *paths],
            cwd=repo, check=True, capture_output=True,
        )
        return set(result.stdout.decode().split("\0")) - {""}

    paths = {name: root / name for name in files(root, *INPUT_PATHS, ANDROID_LIBRARIES)}
    if ANDROID_LIBRARIES in paths:
        sdk = paths.pop(ANDROID_LIBRARIES)
        if not (sdk / ".git").exists():
            raise ValueError("Missing Android library checkout. Run just setup.")
        for name in files(sdk, "core"):
            if name in paths:
                raise ValueError(f"duplicate Android UI input: {name}")
            paths[name] = sdk / name
    return {
        name: sha256(path)
        for name, path in sorted(paths.items())
        if path.is_file()
        and not any(part.startswith(("test", "androidTest")) for part in Path(name).parts)
        and path.suffix not in (".md", ".txt")
    }


def inputs_sha256(inputs: dict[str, str]) -> str:
    value = "".join(f"{path}\0{digest}\n" for path, digest in sorted(inputs.items()))
    return hashlib.sha256(value.encode()).hexdigest()

DISPLAY_PROFILES = {name: {"densityDpi": DENSITY_DPI, "fontScale": 1.0} for name in SCREENS}
DISPLAY_PROFILES["home"] = {"densityDpi": 290, "fontScale": 0.8}
DISPLAY_PROFILES["relay"] = {"densityDpi": 267, "fontScale": 1.5}

HOME_SCROLL_PIXELS = {locale: 0 for locale in LOCALES}

BACKUP_DENSITIES = {"en": 480, "ru": 460, "es": 460, "de": 430, "fr": 460, "fa": 440, "zh-CN": 500}
DNS_DISPLAY_PROFILES = {
    "en": {"densityDpi": 360, "fontScale": 1.0},
    "ru": {"densityDpi": 300, "fontScale": 1.18},
    "es": {"densityDpi": 290, "fontScale": 1.24},
    "de": {"densityDpi": 290, "fontScale": 1.2},
    "fr": {"densityDpi": 290, "fontScale": 1.2},
    "fa": {"densityDpi": 300, "fontScale": 1.0},
    "zh-CN": {"densityDpi": 360, "fontScale": 0.8571429},
}
DISPLAY_OVERRIDES = {
    locale: {
        "backup": {"densityDpi": BACKUP_DENSITIES[locale], "fontScale": round(360 / BACKUP_DENSITIES[locale], 7)},
        "dns-settings": DNS_DISPLAY_PROFILES[locale],
    } for locale in LOCALES
}
DISPLAY_OVERRIDES["en"]["relay"] = {"densityDpi": 271, "fontScale": 1.5}
DISPLAY_OVERRIDES["fa"]["relay"] = {"densityDpi": 241, "fontScale": 1.56}
DISPLAY_OVERRIDES["fa"]["home"] = {"densityDpi": 255, "fontScale": 0.8}
DISPLAY_OVERRIDES["zh-CN"]["relay"] = {"densityDpi": 251, "fontScale": 1.5294118}
DNS_CONTROLS = ("dns-custom-doh-url", "dns-custom-bootstrap", "dns-custom-save", "dns-advanced")
BACKUP_CONTROLS = ("backup-export-button", "backup-share-button", "backup-import-button")
RELAY_ADVANCED = "relay-editor-advanced"
RELAY_EDGE_CONTROLS = ("mode-editor-relay-chip-ru-mobile-relay", RELAY_ADVANCED)
RELAY_SECTIONS = tuple(f"mode-editor-relay-section-{name}"
                       for name in ("tls-transports", "proxy-transports", "quic-transports", "tor"))


def display_profile(locale: str, name: str) -> dict:
    return DISPLAY_OVERRIDES.get(locale, {}).get(name, DISPLAY_PROFILES[name])


def whole_control_in_viewport(bounds: list[int], viewport: list[int]) -> bool:
    if not (isinstance(bounds, list) and isinstance(viewport, list) and len(bounds) == len(viewport) == 4
            and all(type(value) is int for value in bounds + viewport)):
        return False
    left, top, right, bottom = viewport
    return (0 <= left < right <= FRAME_SIZE[0] and 0 <= top < bottom <= FRAME_SIZE[1]
            and left + 4 <= bounds[0] < bounds[2] <= right - 4
            and top + 4 <= bounds[1] < bounds[3] <= bottom - 4)


def matches_control_size(bounds: list[int], width: object, height: object) -> bool:
    return (type(width) is int and type(height) is int and width > 0 and height > 0
            and width <= bounds[2] - bounds[0] <= width + 1
            and height <= bounds[3] - bounds[1] <= height + 1)
