#!/usr/bin/env python3
"""双包拆分审计：检查 A（MaidTales）与 B（MaidTalesCore）的 jar 是否守住了许可边界。

用法：
    python tools/audit_split.py --a <A.jar> --b <B.jar> [--a-src <A 的 src/main/java>]

检查项：
  A 的 jar
    1. 不得含任何资产产物：content/、models/、runtime/、assets/touhou_little_maid/book/、altar/
    2. 不得含 *.bbmodel / gecko/ / tlm_models.json（jar 根）
    3. 不得含 GPL 引擎类：io/github/tlm/folia/game/xqwlight|chess/
    4. 共享 API 及 Molang 运行时仅由 B 携带
  B 的 jar
    5. 必须含 LICENSE / LICENSE-ASSETS / THIRD-PARTY.md（META-INF 下）
    6. 必须含 content/、models/、runtime/、BOOK.DAT、api 类、两个引擎类和一份 Molang
  A 的源码（可选）
    7. 不得出现 xqwlight / folia.game.chess / CChessGame.INSTANCE 的引用
退出码：0 = 全部通过；1 = 有违规。
"""
from __future__ import annotations

import argparse
import sys
import zipfile
from pathlib import Path

FORBIDDEN_A_PREFIXES = (
    "content/",
    "models/",
    "runtime/",
    "assets/touhou_little_maid/book/",
    "altar/",
    "gecko/",
)
FORBIDDEN_A_CLASS_PREFIXES = (
    "io/github/tlm/folia/game/xqwlight/",
    "io/github/tlm/folia/game/chess/",
    "io/github/tlm/folia/api/",
    "io/github/tlm/molang/",
)
REQUIRED_B_ENTRIES = (
    "paper-plugin.yml",
    "META-INF/LICENSE",
    "META-INF/LICENSE-ASSETS",
    "META-INF/THIRD-PARTY.md",
    "content/",
    "models/",
    "runtime/",
    # protocol.txt 由 B 在 onEnable 时写入 runtime 目录，不打进 jar
    "assets/touhou_little_maid/book/cchess/BOOK.DAT",
    "assets/touhou_little_maid/book/wchess/BOOK.DAT",
    "io/github/tlm/folia/api/BoardGame.class",
    "io/github/tlm/folia/api/GarageKitPreviewService.class",
    "io/github/tlm/folia/api/paper/MaidService.class",
    "io/github/tlm/molang/Expr.class",
    "io/github/tlm/molang/MolangContext.class",
    "io/github/tlm/molang/MolangParser.class",
    "io/github/tlm/molang/MolangParser$MathCall.class",
    "io/github/tlm/folia/game/xqwlight/Position.class",
    "io/github/tlm/folia/game/chess/Position.class",
)
A_SRC_FORBIDDEN_MARKERS = (
    "xqwlight",
    "io.github.tlm.folia.game.chess",
    "CChessGame.INSTANCE",
    "WChessGame.INSTANCE",
)


def check_a_jar(path: Path) -> list[str]:
    problems: list[str] = []
    with zipfile.ZipFile(path) as jar:
        names = jar.namelist()
    for name in names:
        if any(name.startswith(prefix) for prefix in FORBIDDEN_A_PREFIXES) or name == "tlm_models.json":
            problems.append(f"A 含资产产物：{name}")
        if name.endswith(".bbmodel"):
            problems.append(f"A 含 bbmodel：{name}")
        if any(name.startswith(prefix) for prefix in FORBIDDEN_A_CLASS_PREFIXES):
            problems.append(f"A 含前置专属类：{name}")
    return problems


def check_b_jar(path: Path) -> list[str]:
    problems: list[str] = []
    with zipfile.ZipFile(path) as jar:
        names = jar.namelist()
    for required in REQUIRED_B_ENTRIES:
        if required.endswith("/"):
            found = any(name.startswith(required) and not name.endswith("/") for name in names)
        else:
            found = required in names
        if not found:
            problems.append(f"B 缺少必需项：{required}")
    seen = set()
    for name in names:
        if name.startswith("io/github/tlm/folia/open/preview/molang/") and name.endswith(".class"):
            problems.append(f"B 含私有预览解析器副本：{name}")
        if name.endswith(".class") and name in seen:
            problems.append(f"B 存在重复类：{name}")
        seen.add(name)
    return problems


def check_a_src(src: Path) -> list[str]:
    problems: list[str] = []
    for java in src.rglob("*.java"):
        text = java.read_text(encoding="utf-8", errors="ignore")
        for marker in A_SRC_FORBIDDEN_MARKERS:
            if marker in text:
                problems.append(f"A 源码仍引用 {marker}：{java}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--a", required=True, type=Path, help="A（MaidTales）的 jar")
    parser.add_argument("--b", required=True, type=Path, help="B（MaidTalesCore）的 jar")
    parser.add_argument("--a-src", type=Path, default=None, help="A 的 src/main/java（可选）")
    args = parser.parse_args()

    problems: list[str] = []
    problems += check_a_jar(args.a)
    problems += check_b_jar(args.b)
    if args.a_src is not None:
        problems += check_a_src(args.a_src)

    if problems:
        print(f"审计失败：{len(problems)} 项违规")
        for problem in problems:
            print("  -", problem)
        return 1
    print("审计通过：共享 API 和 Molang 仅随 B 分发，资产与声明齐全。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
