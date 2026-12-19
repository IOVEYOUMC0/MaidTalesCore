"""Packaging checks for the shared runtime, including intentionally broken archives."""
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest
import warnings
import zipfile


AUDIT = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'audit_split.py'))
PARSER = 'io/github/tlm/molang/MolangParser.class'
CORE = [name + 'fixture' if name.endswith('/') else name for name in AUDIT['REQUIRED_B_ENTRIES']]


class SplitAuditTest(unittest.TestCase):
    def audit(self, plugin, entries):
        with TemporaryDirectory() as tmp:
            jar = Path(tmp) / 'fixture.jar'
            with zipfile.ZipFile(jar, 'w') as archive:
                for name in entries:
                    archive.writestr(name, b'fixture')
            return AUDIT[f'check_{plugin}_jar'](jar)

    def test_main_must_not_bundle_shared_classes(self):
        self.assertEqual([], self.audit('a', ['io/github/tlm/folia/startup/TouhouLittleMaidPlugin.class']))
        for name in (PARSER, 'io/github/tlm/folia/api/paper/MaidService.class'):
            with self.subTest(name=name):
                self.assertTrue(self.audit('a', [name]))

    def test_core_requires_exact_contract_names(self):
        self.assertEqual([], self.audit('b', CORE))
        for name in (PARSER, 'io/github/tlm/folia/api/paper/MaidService.class',
                     'io/github/tlm/folia/api/GarageKitPreviewService.class'):
            with self.subTest(name=name):
                malformed = [entry + '.bak' if entry == name else entry for entry in CORE]
                self.assertTrue(self.audit('b', malformed))

    def test_core_rejects_private_or_duplicate_parser(self):
        private = 'io/github/tlm/folia/open/preview/molang/MolangParser.class'
        self.assertTrue(self.audit('b', [*CORE, private]))
        with warnings.catch_warnings():
            warnings.filterwarnings('ignore', 'Duplicate name:', UserWarning)
            self.assertTrue(self.audit('b', [*CORE, PARSER]))
