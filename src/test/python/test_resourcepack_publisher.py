"""Local publication contract: version set, retry, and notification ordering."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
import zipfile


SCRIPTS = Path(__file__).resolve().parents[2] / "main/resources/scripts"


class PublisherTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.scripts = self.root / "scripts"
        shutil.copytree(SCRIPTS, self.scripts)
        self.catalog = self.scripts / "resourcepack_clients.json"
        self.catalog.write_text(json.dumps({"clients": [
            {"version": "26.3", "protocol": 777, "format": [97, 1], "textures": []}
        ]}))
        source = self.root / "source.zip"
        with zipfile.ZipFile(source, "w") as z:
            z.writestr("pack.mcmeta", json.dumps({"pack": {
                "pack_format": 75, "min_format": 75, "max_format": 9999
            }}))
            z.writestr("assets/example/atlases/blocks.json", json.dumps({"sources": [
                {"type": "directory", "source": "items", "prefix": "items/"}
            ]}))
            z.writestr("assets/example/textures/items/coin.png", b"fixture bytes")
        self.aws = self.root / "aws"
        self.aws.write_text('''#!/usr/bin/env python3
import os, pathlib, shutil, sys
root = pathlib.Path(os.environ['FAKE_ROOT'])
if sys.argv[1:3] == ['s3api', 'head-object']:
    path = root / 'bucket' / sys.argv[sys.argv.index('--key') + 1]
    if not path.exists(): sys.exit(1)
    query = sys.argv[sys.argv.index('--query') + 1]
    key = os.environ.get('FAKE_SHA_FIELD', 'sha256')
    digest = path.with_suffix('.metadata').read_text() if 'Metadata.' + key in query else 'None'
    print(str(path.stat().st_size) + '\\t' + digest)
    sys.exit(0)
source, target = sys.argv[3:5]
if target == '-':
    path = root / 'bucket' / source.rsplit('/', 1)[-1]
    if not path.exists(): sys.exit(1)
    sys.stdout.buffer.write(path.read_bytes()); sys.exit(0)
name = target.rsplit('/', 1)[-1]
with (root / 'actions').open('a') as f: f.write('upload:' + name + '\\n')
if name == os.environ.get('FAIL_OBJECT'): sys.exit(2)
dest = root / 'bucket' / name
dest.parent.mkdir(exist_ok=True)
if source == '-': dest.write_bytes(sys.stdin.buffer.read())
else: shutil.copyfile(source, dest)
if '--metadata' in sys.argv:
    dest.with_suffix('.metadata').write_text(sys.argv[sys.argv.index('--metadata') + 1].split('=', 1)[1])
''')
        self.redis = self.root / "redis"
        self.redis.write_text('''#!/usr/bin/env python3
import os, pathlib, sys
root = pathlib.Path(os.environ['FAKE_ROOT'])
if 'PUBLISH' in sys.argv:
    value = sys.argv[sys.argv.index('PUBLISH') + 2].split('v1:', 1)[1]
    sha, request = value.split(':')
    (root / 'ack').write_text('v1:' + request + ':' + sha)
    with (root / 'actions').open('a') as f: f.write('notify\\n')
    print(1)
elif 'HGET' in sys.argv: print((root / 'ack').read_text())
else: sys.exit(2)
''')
        self.aws.chmod(0o700)
        self.redis.chmod(0o700)
        self.env = dict(os.environ, AWS_ACCESS_KEY_ID="test", AWS_SECRET_ACCESS_KEY="test",
                        RP_SOURCE=str(source), AWS_CLI=str(self.aws), FAKE_ROOT=str(self.root),
                        RP_VARIANTS_ENABLED="1", IA_MIRROR_ENABLED="0", RP_NOTIFY_ENABLED="1",
                        REDIS_CLI=str(self.redis), REDIS_HOST="unused", REDIS_PORT="6379",
                        REDIS_SERVER_NAME="spawn", REDIS_WIRE_DELIMITER="<>#<>#<>",
                        RP_PUBLISHED_CHANNEL="arc.resourcepack.published", RP_PUBLISHED_ACK_KEY="test")

    def publish(self, ok=True):
        result = subprocess.run(["bash", str(self.scripts / "resourcepack_sync.sh")],
                                env=self.env, text=True, capture_output=True, timeout=60)
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)

    def test_complete_set_then_notify_then_manifest_and_retry_variant_only_change(self):
        self.publish()
        actions = (self.root / "actions").read_text().splitlines()
        self.assertEqual(actions, ["upload:RusCraftingResource.zip", "upload:RusCraftingResource-26.3.zip",
                                   "notify", "upload:RusCraftingResource.zip.sha256"])
        manifest = self.root / "bucket/RusCraftingResource.zip.sha256"
        original_manifest = manifest.read_text()
        original_notification_sha = (self.root / "ack").read_text().split(":")[-1]
        self.assertEqual(len(original_manifest.splitlines()), 2)
        self.publish()
        self.assertEqual((self.root / "actions").read_text().splitlines(), actions)
        catalog = json.loads(self.catalog.read_text())
        catalog["clients"][0]["textures"].append("minecraft:items/new_coin")
        self.catalog.write_text(json.dumps(catalog))
        self.publish()
        changed_manifest = manifest.read_text()
        self.assertEqual(original_manifest.splitlines()[0], changed_manifest.splitlines()[0])
        self.assertNotEqual(original_manifest.splitlines()[1], changed_manifest.splitlines()[1])
        changed_notification_sha = (self.root / "ack").read_text().split(":")[-1]
        self.assertNotEqual(original_notification_sha, changed_notification_sha)
        self.assertEqual(original_notification_sha, hashlib.sha256(original_manifest.encode()).hexdigest())
        self.assertEqual(changed_notification_sha, hashlib.sha256(changed_manifest.encode()).hexdigest())
        self.assertEqual((self.root / "actions").read_text().splitlines(), actions * 2)

    def test_unchanged_yandex_objects_skip_upload_and_notification(self):
        self.env["FAKE_SHA_FIELD"] = "Sha256"
        self.publish()
        actions = (self.root / "actions").read_text()
        self.publish()
        self.assertEqual((self.root / "actions").read_text(), actions)

        # A stale digest must still repair a same-size object.
        pack = self.root / "bucket/RusCraftingResource.zip"
        pack.with_suffix(".metadata").write_text("0" * 64)
        self.publish()
        self.assertEqual((self.root / "actions").read_text(), actions * 2)

    def test_failed_variant_upload_never_notifies_or_commits_manifest(self):
        self.env["FAIL_OBJECT"] = "RusCraftingResource-26.3.zip"
        self.publish(ok=False)
        self.assertNotIn("notify", (self.root / "actions").read_text())
        self.assertFalse((self.root / "bucket/RusCraftingResource.zip.sha256").exists())
        del self.env["FAIL_OBJECT"]
        self.publish()
        self.assertTrue((self.root / "bucket/RusCraftingResource.zip.sha256").exists())

    def test_unchanged_manifest_repairs_missing_or_replaced_objects(self):
        self.publish()
        variant = self.root / "bucket/RusCraftingResource-26.3.zip"
        expected = variant.read_bytes()
        variant.unlink()
        self.publish()
        self.assertEqual(variant.read_bytes(), expected)
        variant.write_bytes(b"different bytes")
        variant.with_suffix('.metadata').write_text('different-sha')
        self.publish()
        self.assertEqual(variant.read_bytes(), expected)


class MirrorTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.lock = self.root / ".mc-ops/itemsadder-mirror/.lock"
        self.source = self.root / "classic/plugins/ItemsAdder"
        self.target = self.root / "classic_survival/plugins/ItemsAdder"
        self.caches = ("custom_fires_ids_cache.yml", "font_images_unicode_cache.yml",
                       "items_ids_cache.yml", "real_blocks_ids_cache.yml", "real_blocks_note_ids_cache.yml",
                       "real_transparent_blocks_ids_cache.yml", "real_wire_ids_cache.yml")
        for directory, version in ((self.source, "new"), (self.target, "old")):
            (directory / "contents").mkdir(parents=True)
            (directory / "contents" / version).write_text(version)
            (directory / "storage").mkdir()
            for cache in self.caches:
                (directory / "storage" / cache).write_text(f"{version}: {cache}")
        (self.target / "storage/local").write_text("untouched")
        (self.source / "output").mkdir()
        self.env = dict(os.environ, PATH=f"{self.root}:{os.environ['PATH']}",
                        RP_SOURCE=str(self.source / "output/generated.zip"),
                        IA_MIRROR_ENABLED="1", IA_MIRROR_ONLY="1", IA_MIRROR_TARGETS="classic_survival=survival",
                        TEST_LOCK=str(self.lock))

    def command(self, name, body):
        path = self.root / name
        path.write_text("#!/bin/sh\nset -eu\n" + body)
        path.chmod(0o700)

    def mirror(self, ok=False):
        result = subprocess.run(["bash", str(SCRIPTS / "resourcepack_sync.sh")],
                                env=self.env, text=True, capture_output=True, timeout=15)
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)
        self.assertEqual((self.target / "storage/local").read_text(), "untouched")
        self.assertFalse(list(self.target.glob(".arc-mirror-staging.*")))
        return result.stdout + result.stderr

    def assert_version(self, version):
        self.assertEqual(list((self.target / "contents").iterdir()), [self.target / "contents" / version])
        for cache in self.caches:
            self.assertEqual((self.target / "storage" / cache).read_text(), f"{version}: {cache}")

    def test_term_after_rename_restores_all_paths_and_unlocks_before_cleanup(self):
        self.command("mv", """
/bin/mv "$@"
case "$INTERRUPT_AFTER:$2" in
  backup:*/ItemsAdder/contents|install:*/.arc-mirror-staging.*/storage/items_ids_cache.yml)
    kill -TERM "$PPID" ;;
esac
""")
        self.command("rm", """
if [ -d "$TEST_LOCK" ]; then echo "lock still held during cleanup" >&2; exit 1; fi
exec /bin/rm "$@"
""")
        for phase in ("backup", "install"):
            with self.subTest(phase=phase):
                self.env["INTERRUPT_AFTER"] = phase
                self.assertIn("Interrupted classic_survival ItemsAdder replacement", self.mirror())
                self.assert_version("old")
                self.assertFalse(self.lock.exists())

    def test_replacement_failure_rolls_back_and_next_attempt_succeeds(self):
        self.command("mv", """
case "$2" in
  */.arc-mirror-staging.*/storage/items_ids_cache.yml) exit 33 ;;
esac
exec /bin/mv "$@"
""")
        self.assertIn("Unable to activate classic_survival ItemsAdder storage/items_ids_cache.yml", self.mirror())
        self.assert_version("old")
        self.assertFalse(self.lock.exists())
        (self.root / "mv").unlink()
        self.mirror(ok=True)
        self.assert_version("new")
        self.assertFalse(self.lock.exists())

    def test_term_during_lock_acquisition_releases_own_lock(self):
        self.command("mkdir", """
/bin/mkdir "$@"
if [ "$2" = "$TEST_LOCK" ]; then kill -TERM "$PPID"; fi
""")
        self.mirror()
        self.assertFalse(self.lock.exists())
        self.assert_version("old")

    def test_existing_lock_is_left_intact(self):
        self.lock.mkdir(parents=True)
        self.assertIn("Another ItemsAdder mirror is already running", self.mirror())
        self.assertTrue(self.lock.is_dir())
        self.assert_version("old")


if __name__ == "__main__":
    unittest.main()
