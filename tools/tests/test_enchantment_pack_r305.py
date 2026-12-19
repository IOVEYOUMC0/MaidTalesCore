"""手写附魔数据包：真实释放逻辑的 IO 执行测试 + JSON/注册契约（B）。

生产类 ``MaidEnchantmentPack`` 和 ``PackMetaCompat`` 使用临时的 Paper/Bukkit 版本接口，
由 ``fixtures/enchantment_pack_r305`` 的
``EnchantmentPackIoRegression`` 在临时目录里真跑「首次释放 / 幂等 / 服主修改保留 /
旧版本升级 / 无清单保留 / jar 缺文件」六种场景。

数据包格式证据来自本地实测，不是照抄 FD：
- ``build/portable-smoke-folia*/versions/26.3/paper-26.3.jar`` 的 ``version.json``：
  ``data_major=121, data_minor=0``；同包内置 ``data/minecraft/datapacks/*/pack.mcmeta``
  使用 ``min_format``/``max_format``（26.3 为 121/121）。
- 26.2：``data_major=107, data_minor=1``；26.1.2：``data_major=101, data_minor=1``。
- 26.1.2/26.3 的 ``PackFormat$IntermediaryFormat`` 把 ``min_format`` 解到
  ``BOTTOM_CODEC``（缺省 minor=0）、``max_format`` 解到 ``TOP_CODEC``（缺省 minor=MAX），
  所以 ``min_format=101`` 表示 101.0 起、``max_format=121`` 表示 121.* 止，覆盖
  26.1.2~26.3 的全部已实测格式；FD 的 ``max_format=150`` 是对未来版本的上限猜测，本包不复制。

不启动服务器、不跑 Gradle；缺少 JDK 直接失败，不跳过。
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PLUGIN = ROOT / 'plugin'
PACK_RESOURCES = PLUGIN / 'src/main/resources/datapacks/maid_enchantments'
OPEN_JAVA = PLUGIN / 'src/main/java/io/github/tlm/folia/open'
PAPER_PLUGIN_YML = PLUGIN / 'src/main/resources/paper-plugin.yml'
FIXTURES = Path(__file__).parent / 'fixtures' / 'enchantment_pack_r305'
PACKAGE = 'io/github/tlm/folia/open'
MAIN_CLASS = PACKAGE.replace('/', '.') + '.EnchantmentPackIoRegression'

# 与原模组 26.1.2 的 generated/resources 数据逐字段一致（只迁移到数据包，不改数值语义）；
# 数据包额外带英文 fallback（见 EN_FALLBACKS），比对时单独验证。
ENCHANTMENTS = {
    'impeding': {
        'anvil_cost': 1,
        'description': {'translate': 'enchantment.touhou_little_maid.impeding'},
        'max_cost': {'base': 15, 'per_level_above_first': 8},
        'max_level': 4,
        'min_cost': {'base': 10, 'per_level_above_first': 8},
        'slots': ['mainhand'],
        'supported_items': '#touhou_little_maid:gohei_enchantable',
        'weight': 5,
    },
    'speedy': {
        'anvil_cost': 2,
        'description': {'translate': 'enchantment.touhou_little_maid.speedy'},
        'max_cost': {'base': 30, 'per_level_above_first': 10},
        'max_level': 2,
        'min_cost': {'base': 25, 'per_level_above_first': 10},
        'slots': ['mainhand'],
        'supported_items': '#touhou_little_maid:gohei_enchantable',
        'weight': 2,
    },
    'enders_ender': {
        'anvil_cost': 4,
        'description': {'translate': 'enchantment.touhou_little_maid.enders_ender'},
        'max_cost': {'base': 50, 'per_level_above_first': 0},
        'max_level': 1,
        'min_cost': {'base': 20, 'per_level_above_first': 0},
        'slots': ['mainhand'],
        'supported_items': '#touhou_little_maid:gohei_enchantable',
        'weight': 1,
    },
}

# 数据包 description 是 translate 组件，客户端缺语言包时用这里的英文 fallback。
EN_FALLBACKS = {
    'impeding': 'Impeding Danmaku',
    'speedy': 'Speedy Danmaku',
    'enders_ender': "Ender's Ender",
}


def create_directory_link(link: Path, target: Path) -> bool:
    """创建目录符号链接/Windows 目录联接点；平台权限不支持时返回 False（测试改用普通目录验证守卫）。"""
    if os.name == 'nt':
        result = subprocess.run(['cmd', '/c', 'mklink', '/J', str(link), str(target)],
                                capture_output=True)
        return result.returncode == 0 and link.exists()
    try:
        os.symlink(target, link, target_is_directory=True)
        return True
    except (OSError, NotImplementedError):
        return False


def remove_directory_link(link: Path) -> None:
    """只删除链接/联接点本身，不跟随到目标目录。"""
    try:
        if os.name == 'nt':
            os.rmdir(link)
        else:
            os.unlink(link)
    except OSError:
        pass


def java_tool(name: str) -> str:
    home = os.environ.get('JAVA_HOME')
    tool = str(Path(home) / 'bin' / (name + ('.exe' if os.name == 'nt' else ''))) if home else shutil.which(name)
    if not tool or not Path(tool).is_file():
        raise RuntimeError(f'{name} required; set JAVA_HOME to JDK 25')
    return tool


def load_json(path: Path):
    return json.loads(path.read_text(encoding='utf-8'))


def resource_files() -> list[str]:
    return sorted(str(path.relative_to(PACK_RESOURCES)).replace(os.sep, '/')
                  for path in PACK_RESOURCES.rglob('*') if path.is_file())


def java_whitelist() -> list[str]:
    source = (OPEN_JAVA / 'MaidEnchantmentPack.java').read_text(encoding='utf-8')
    literal = source.split('public static final List<String> FILES = List.of(', 1)[1].split(');', 1)[0]
    return re.findall(r'"([^"]+)"', literal)


def code_only(source: str) -> str:
    """去掉注释与字符串字面量，便于做顺序/调用契约检查。"""
    return re.sub(r'//[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"', lambda m: ' ' * len(m.group()), source)


def java_block(source: str, marker: str) -> str:
    masked = code_only(source)
    begin = masked.index(marker)
    opening = masked.index('{', begin)
    depth = 0
    for end in range(opening, len(masked)):
        depth += (masked[end] == '{') - (masked[end] == '}')
        if depth == 0:
            return source[begin:end + 1]
    raise AssertionError(f'unclosed block: {marker}')


class EnchantmentPackIoExecutionTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        FIXTURES.mkdir(parents=True, exist_ok=True)
        cls.work = tempfile.TemporaryDirectory(prefix='compiled-', dir=FIXTURES)
        cls.addClassCleanup(cls.work.cleanup)
        classes = Path(cls.work.name) / 'classes'
        package_dir = classes / PACKAGE
        package_dir.mkdir(parents=True, exist_ok=True)
        paper = classes / 'ServerBuildInfo.java'
        paper.write_text('''package io.papermc.paper;
            public class ServerBuildInfo {
                public static ServerBuildInfo buildInfo() { return new ServerBuildInfo(); }
                public String minecraftVersionId() { return "26.3"; }
            }
        ''', encoding='utf-8')
        bukkit = classes / 'Bukkit.java'
        bukkit.write_text('''package org.bukkit;
            public class Bukkit {
                public static String getMinecraftVersion() { return "26.3"; }
            }
        ''', encoding='utf-8')
        subprocess.run([java_tool('javac'), '-encoding', 'UTF-8', '-d', str(classes),
                        str(paper), str(bukkit), str(OPEN_JAVA / 'PackMetaCompat.java'),
                        str(OPEN_JAVA / 'MaidEnchantmentPack.java'),
                        str(FIXTURES / 'EnchantmentPackIoRegression.java')],
                       cwd=ROOT, check=True)
        cls.java = java_tool('java')
        cls.classes = classes
        # source 目录模拟 jar 内的资源树：v1 为当前内容，v2 改一个附魔文件模拟升级。
        cls.source_v1 = Path(cls.work.name) / 'source-v1'
        shutil.copytree(PACK_RESOURCES, cls.source_v1)
        cls.source_v2 = Path(cls.work.name) / 'source-v2'
        shutil.copytree(PACK_RESOURCES, cls.source_v2)
        impeding = cls.source_v2 / 'data/touhou_little_maid/enchantment/impeding.json'
        impeding.write_text(impeding.read_text(encoding='utf-8') + '\n', encoding='utf-8')
        cls.source_missing = Path(cls.work.name) / 'source-missing'
        shutil.copytree(PACK_RESOURCES, cls.source_missing)
        (cls.source_missing / 'data/touhou_little_maid/enchantment/speedy.json').unlink()

    def run_case(self, case: str, source_v1: Path, source_v2: Path | None = None,
                 data: Path | None = None):
        target = Path(data) if data is not None else Path(tempfile.mkdtemp(dir=self.work.name))
        args = [self.java, '-ea', '-cp', str(self.classes), MAIN_CLASS, case, str(target), str(source_v1)]
        if source_v2 is not None:
            args.append(str(source_v2))
        subprocess.run(args, cwd=ROOT, check=True)

    def test_first_release_writes_whitelist_only(self):
        data = Path(tempfile.mkdtemp(dir=self.work.name))
        self.run_case('fresh', self.source_v1, data=data)
        metadata = load_json(data / 'datapacks/maid_enchantments/pack.mcmeta')
        self.assertEqual({'description': 'MaidTalesCore built-in enchantments',
                          'min_format': 88, 'max_format': 121}, metadata['pack'])

    def test_repeat_release_is_idempotent(self):
        self.run_case('same', self.source_v1)

    def test_operator_edit_preserved_and_deleted_file_restored(self):
        self.run_case('user-edit', self.source_v1)

    def test_old_unmodified_release_is_upgraded(self):
        self.run_case('upgrade', self.source_v1, self.source_v2)

    def test_missing_manifest_keeps_differing_file(self):
        self.run_case('no-manifest', self.source_v1, self.source_v2)

    def test_missing_jar_resource_marks_pack_unusable(self):
        self.run_case('missing-bundle', self.source_missing)

    def test_guard_accepts_ordinary_paths(self):
        data = Path(tempfile.mkdtemp(dir=self.work.name))
        self.run_case('guard-normal', self.source_v1, data=data)
        # 普通路径仍应正常释放，守卫不能误杀。
        self.run_case('fresh', self.source_v1, data=data)

    def test_release_rejects_linked_data_directory(self):
        workspace = Path(tempfile.mkdtemp(dir=self.work.name))
        outside = workspace / 'outside'
        outside.mkdir()
        link = workspace / 'data-link'
        if not create_directory_link(link, outside):
            # 平台不允许创建符号链接/联接点：不跳过本用例，改用已存在普通目录路径验证守卫不误杀。
            self.run_case('guard-normal', self.source_v1, data=outside)
            return
        try:
            self.run_case('linked-data', self.source_v1, data=link)
            self.assertFalse((outside / 'datapacks').exists(), '链接目标里不得被创建数据包目录')
        finally:
            remove_directory_link(link)

    def test_release_rejects_linked_datapacks_directory(self):
        workspace = Path(tempfile.mkdtemp(dir=self.work.name))
        data = workspace / 'data'
        data.mkdir()
        outside = workspace / 'outside'
        outside.mkdir()
        link = data / 'datapacks'
        if not create_directory_link(link, outside):
            self.run_case('guard-normal', self.source_v1, data=data)
            return
        try:
            self.run_case('linked-datapacks', self.source_v1, data=data)
            self.assertEqual([], list(outside.iterdir()), '链接目标里不得出现数据包或释放清单')
        finally:
            remove_directory_link(link)


class EnchantmentPackDataTest(unittest.TestCase):
    def test_enchantment_definitions_match_mod_values(self):
        for name, expected in ENCHANTMENTS.items():
            with self.subTest(enchantment=name):
                actual = load_json(PACK_RESOURCES / f'data/touhou_little_maid/enchantment/{name}.json')
                description = dict(actual['description'])
                # 新增的英文 fallback 不参与“与源模组逐字段相等”的比对，单独验证非空且为约定英文名。
                fallback = description.pop('fallback', None)
                self.assertIsInstance(fallback, str, f'{name} 的 description 需要英文 fallback')
                self.assertTrue(fallback.strip(), f'{name} 的英文 fallback 不能为空')
                self.assertEqual(EN_FALLBACKS[name], fallback)
                self.assertEqual(expected, {**actual, 'description': description})

    def test_enchantment_ids_and_lang_keys_use_mod_namespace(self):
        for name, expected in ENCHANTMENTS.items():
            with self.subTest(enchantment=name):
                path = PACK_RESOURCES / f'data/touhou_little_maid/enchantment/{name}.json'
                resolved_id = '/'.join(path.parts[path.parts.index('data') + 3:]).removesuffix('.json')
                self.assertEqual(f'touhou_little_maid:{resolved_id}', f'touhou_little_maid:{name}')
                self.assertEqual(f'enchantment.touhou_little_maid.{name}',
                                 expected['description']['translate'])

    def test_pack_metadata_covers_supported_26x_versions(self):
        pack = load_json(PACK_RESOURCES / 'pack.mcmeta')['pack']
        self.assertNotIn('pack_format', pack, '26.x 应使用 min_format/max_format 范围')
        # 本地 26.1.2/26.2/26.3 服务端 version.json 的 data_major 实测值。
        self.assertEqual(101, pack['min_format'])
        self.assertEqual(121, pack['max_format'])
        for version_major in (101, 107, 121):
            self.assertLessEqual(pack['min_format'], version_major)
            self.assertGreaterEqual(pack['max_format'], version_major)
        self.assertTrue(str(pack.get('description', '')).strip())

    def test_supported_items_tag_is_empty(self):
        tag = load_json(PACK_RESOURCES / 'data/touhou_little_maid/tags/item/gohei_enchantable.json')
        self.assertEqual({'values': []}, tag,
                         'supported_items 必须是空的 TLM gohei 标签：原版不得自动提供，A 侧按 CE ID 白名单控制')

    def test_vanilla_distribution_tags(self):
        expected = {
            'non_treasure': ['touhou_little_maid:speedy', 'touhou_little_maid:impeding'],
            'treasure': ['touhou_little_maid:enders_ender'],
            'tradeable': ['touhou_little_maid:enders_ender'],
        }
        for tag, values in expected.items():
            with self.subTest(tag=tag):
                actual = load_json(PACK_RESOURCES / f'data/minecraft/tags/enchantment/{tag}.json')
                self.assertEqual({'values': values}, actual)

    def test_resource_file_set_matches_release_whitelist(self):
        self.assertEqual(sorted(java_whitelist()), resource_files(),
                         'jar 内静态文件必须与 MaidEnchantmentPack.FILES 白名单完全一致，避免漏释放/多释放')

    def test_every_json_resource_parses(self):
        for relative in resource_files():
            if relative.endswith('.json'):
                with self.subTest(file=relative):
                    load_json(PACK_RESOURCES / relative)


class EnchantmentPackBootstrapContractTest(unittest.TestCase):
    def test_paper_plugin_declares_bootstrapper(self):
        yml = PAPER_PLUGIN_YML.read_text(encoding='utf-8')
        self.assertIn('name: MaidTalesCore', yml.splitlines())
        contract = ROOT / 'api/src/main/java/io/github/tlm/folia/api/TLMContentContract.java'
        self.assertIn('PLUGIN_NAME = "MaidTalesCore"', contract.read_text(encoding='utf-8'))
        self.assertIn('bootstrapper: io.github.tlm.folia.open.MaidEnchantmentBootstrap', yml)
        self.assertIn('load: STARTUP', yml)
        self.assertIn('main: io.github.tlm.folia.open.OpenPlugin', yml)

    def test_bootstrap_registers_after_release(self):
        boot = (OPEN_JAVA / 'MaidEnchantmentBootstrap.java').read_text(encoding='utf-8')
        self.assertIn('implements PluginBootstrap', boot)
        self.assertIn('LifecycleEvents.DATAPACK_DISCOVERY', boot)
        masked = code_only(boot)
        release_at = masked.index('MaidEnchantmentPack.release(')
        usable_at = masked.index('.usable()')
        discover_at = masked.index('.discoverPack(')
        self.assertLess(release_at, usable_at, '必须先释放文件再判断可用性')
        self.assertLess(usable_at, discover_at, '必须在数据包文件齐全后才注册')
        self.assertIn('MaidEnchantmentPack.PACK_NAME', boot)
        self.assertIn('Datapack.Position.TOP', boot)
        self.assertNotIn('autoEnableOnServerStart(true)', masked)
        self.assertIn('context.getPluginMeta().getName() + "/" + MaidEnchantmentPack.PACK_NAME', boot)
        self.assertLess(masked.index('hasPackDiscovered(discoveredName)'), discover_at)
        self.assertIn('"/datapacks/" + MaidEnchantmentPack.PACK_NAME + "/" + relative', boot,
                      '只按白名单相对路径读取 jar 资源，不遍历目录')

    def test_registration_failure_does_not_abort_server_start(self):
        boot = (OPEN_JAVA / 'MaidEnchantmentBootstrap.java').read_text(encoding='utf-8')
        catch_block = code_only(java_block(boot, 'catch (Throwable failure)'))
        self.assertIn('logger.error(', catch_block)
        fatal = java_block(catch_block, 'if (failure instanceof VirtualMachineError vm)')
        self.assertIn('throw vm;', fatal)
        self.assertNotIn('throw', catch_block.replace(fatal, ''), '普通异常必须记录后继续')
        # 捕获只隔离发现阶段错误：不能宣称能兜住后续注册表加载（服主改坏 JSON 仍可能阻塞启动）。
        self.assertIn('注册表加载', boot)
        self.assertNotIn('拖垮整个服务端', boot)
        # jar 内缺文件时返回错误日志并跳过注册，而不是注册半个数据包。
        masked = code_only(boot)
        usable_at = masked.index('.usable()')
        missing_log_at = masked.index('release.missing()')
        discover_at = masked.index('.discoverPack(')
        self.assertLess(usable_at, missing_log_at)
        self.assertLess(missing_log_at, discover_at)
        self.assertIn('return;', boot[missing_log_at:discover_at])

    def test_null_discovery_result_is_treated_as_failure(self):
        # Paper 26.2 曾在注册表未就绪时让 discoverPack 返回空；必须按失败处理，不能打成功日志。
        boot = (OPEN_JAVA / 'MaidEnchantmentBootstrap.java').read_text(encoding='utf-8')
        self.assertIn('DiscoveredDatapack discovered = event.registrar().discoverPack(', boot)
        self.assertIn('if (discovered == null)', boot)
        failure_branch = java_block(boot, 'if (discovered == null)')
        self.assertIn('logger.error(', failure_branch)
        self.assertIn('return;', failure_branch)

    def test_static_resources_are_packed_by_default(self):
        # 数据包是普通 src/main/resources 资源；构建脚本没有排除 datapacks，默认 processResources 会打进 jar。
        script = (PLUGIN / 'build.gradle.kts').read_text(encoding='utf-8')
        self.assertNotIn('exclude("datapacks', script)
        self.assertNotIn('setIncludes', script)
        # paper-plugin.yml 与数据包在同一个 resources 根下，bootstrapper 才能用固定路径读 jar 资源。
        self.assertTrue((PLUGIN / 'src/main/resources/datapacks/maid_enchantments/pack.mcmeta').is_file())
        self.assertTrue((PLUGIN / 'src/main/resources/paper-plugin.yml').is_file())

    def test_pack_helper_has_no_server_dependency_and_no_directory_walk(self):
        pack = (OPEN_JAVA / 'MaidEnchantmentPack.java').read_text(encoding='utf-8')
        masked = code_only(pack)
        for forbidden in ('org.bukkit', 'io.papermc', 'net.minecraft'):
            self.assertNotIn(forbidden, masked, '释放逻辑必须是纯 IO，可在无服务器环境执行')
        self.assertNotIn('Files.walk(', masked, '只按白名单释放，不遍历目录')
        self.assertIn('writeViaTemporaryFile(', masked)
        # 原子移动只是优先路径：不支持时必须退化为普通覆盖，文档不能宣称始终原子。
        self.assertIn('ATOMIC_MOVE', masked)
        self.assertIn('AtomicMoveNotSupportedException', masked)
        self.assertIn('不是原子的', pack)
        self.assertNotIn('writeAtomically(', masked)

    def test_release_rejects_linked_paths_before_writing(self):
        pack = (OPEN_JAVA / 'MaidEnchantmentPack.java').read_text(encoding='utf-8')
        masked = code_only(pack)
        self.assertIn('rejectLinkedPath(', masked)
        self.assertIn('rejectLinkedPath(packDir)', masked)
        self.assertIn('rejectLinkedPath(manifestPath)', masked)
        self.assertIn('rejectLinkedPath(target)', masked)
        # 必须先检查再 createDirectories，否则会跟随链接把目录建到插件数据目录之外。
        self.assertLess(masked.index('rejectLinkedPath(packDir)'),
                        masked.index('Files.createDirectories(packDir)'))
        # Windows junction 在 NOFOLLOW 属性里是 other，必须和 symbolic link 一起拒绝。
        self.assertIn('isSymbolicLink(', masked)
        self.assertIn('isOther()', masked)
        self.assertIn('NOFOLLOW_LINKS', masked)

    def test_client_language_fallback_ships_with_ce_resource_pack(self):
        # 附魔名走原版 translate 组件；客户端英文 fallback 来自 CE 资源包里随包释放的原模组 lang。
        generator = (ROOT / 'converter/src/main/java/io/github/tlm/converter/content/ContentPackGenerator.java'
                     ).read_text(encoding='utf-8')
        self.assertIn('"lang"', generator, '转换器必须把原模组 lang 复制进 CE 资源包')
        self.assertIn('copyDir(assets.resolve(dir), resourcepack.resolve(dir))', generator)


if __name__ == '__main__':
    unittest.main(verbosity=2)
