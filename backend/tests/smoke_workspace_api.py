"""Workspace API smoke tests against isolated WireMock 3.13.2 containers.

Build the JAR first. Uses random local ports; no project Workspace files are used.
Requires Python 3 and Docker, with no additional Python packages.
"""
from contextlib import contextmanager
import os
import hashlib
import json
from pathlib import Path
import stat
import subprocess
import tempfile
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request
import uuid


class WireMockFixture(unittest.TestCase):
    writable = False
    scenarios_writable = False
    creation_umask = None
    empty_scenarios_root = False
    native_response_files = False
    max_file_bytes = 256
    use_default_workspace_settings = False

    @classmethod
    def setUpClass(cls):
        cls.backend = Path(__file__).resolve().parents[1]
        cls.temporary = tempfile.TemporaryDirectory(prefix="zeta-api-")
        cls.addClassCleanup(cls.temporary.cleanup)
        base = Path(cls.temporary.name)
        base.chmod(0o755)
        cls.workspace = base / "workspace"
        cls.scenarios = cls.workspace / "scenarios"
        cls.responses = cls.workspace / "__files"
        mapping = cls.scenarios / "team/quote/mappings"
        (mapping / "auth/mappings").mkdir(parents=True)
        (cls.responses / "empty").mkdir(parents=True)
        (cls.responses / "link-cases").mkdir()
        (cls.scenarios / "link-cases/candidate").mkdir(parents=True)
        cls.json_text = '{\r\n  "request": {"method": "GET", "url": "/api/check"},\r\n  "response": {"status": 200}\r\n}\r\n'
        cls.xml_text = '\ufeff<reply>\r\n  <text>\u041f\u0440\u0438\u0432\u0435\u0442</text>\r\n</reply>\r\n'
        (mapping / "tariff.json").write_bytes(cls.json_text.encode("utf-8"))
        (cls.responses / "payload.xml").write_bytes(cls.xml_text.encode("utf-8"))
        for name, content in {"empty.txt": b"", "limit.txt": b"x" * 256, "large.txt": b"x" * 257,
                              "invalid.bin": b"\xc3\x28", "binary.bin": b"a\x00b", "space + name.txt": b"literal",
                              "%2e%2e": b"encoded-name", "private.txt": b"private", ".gitkeep": b""}.items():
            (cls.responses / name).write_bytes(content)
        (cls.responses / "private-dir").mkdir()
        (cls.responses / "template/mappings").mkdir(parents=True)
        for path in cls.workspace.rglob("*"):
            path.chmod(0o755 if path.is_dir() else 0o644)
        cls.workspace.chmod(0o755)
        (cls.responses / "private.txt").chmod(0o600)
        (cls.responses / "private-dir").chmod(0o755)
        (cls.responses / "readonly-create-parent").mkdir(mode=0o777)
        (cls.responses / "readonly-create-parent").chmod(0o777)
        (cls.responses / "readonly-create-parent/delete.txt").write_bytes(b"keep on read-only mount")
        (cls.responses / "readonly-create-parent/delete.txt").chmod(0o666)
        if cls.writable:
            cls.responses.chmod(0o777)
            save = cls.responses / "save"
            save.mkdir(mode=0o777)
            save.chmod(0o777)
            for name in ["body.xml", "body.json", "body.txt", "space + name.txt", "%2e%2e"]:
                (save / name).write_bytes(b"old")
                (save / name).chmod(0o666)
            (save / "private.txt").write_bytes(b"private")
            (save / "private.txt").chmod(0o444)
            for name, mode in [("locked", 0o555), ("sticky", 0o1777)]:
                folder = save / name
                folder.mkdir()
                (folder / "body.txt").write_bytes(b"original\r\n")
                (folder / "body.txt").chmod(0o666)
                folder.chmod(mode)
        (cls.responses / "readonly-mount.txt").write_bytes(b"original read-only mount")
        (cls.responses / "readonly-mount.txt").chmod(0o666)
        (cls.scenarios / "readonly-create-parent").mkdir()
        (cls.scenarios / "readonly-create-parent").chmod(0o777)
        (cls.scenarios / "readonly-create-parent/delete.txt").write_bytes(b"preserve on read-only mount")
        (cls.scenarios / "readonly-create-parent/delete.txt").chmod(0o666)
        if cls.scenarios_writable:
            cls.scenarios.chmod(0o777)
            (cls.scenarios / "create-locked").mkdir()
            (cls.scenarios / "create-locked").chmod(0o555)
        if cls.empty_scenarios_root:
            cls.scenarios = cls.workspace / "empty-scenarios"
            cls.scenarios.mkdir()
            cls.scenarios.chmod(0o777)
        cls.before = cls.snapshot()
        cls.container = "zeta-api-smoke-" + uuid.uuid4().hex[:10]
        jar_directory = cls.backend / "extensions"
        if not (jar_directory / "zeta-wiremock-extension.jar").is_file():
            raise RuntimeError("Build the extension JAR before running Docker smoke tests")
        cls.addClassCleanup(lambda: subprocess.run(["docker", "rm", "-f", cls.container],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL))
        command = [
            "docker", "run", "--rm", "-d", "--name", cls.container, "--user", "65534:65534",
            "-p", "127.0.0.1::8080",
            "--tmpfs", "/home/wiremock/mappings:rw,mode=1777",
            "--mount", "type=bind,source=" + str(jar_directory) + ",target=/var/wiremock/extensions,readonly",
            "--mount", "type=bind,source=" + str(cls.workspace) + ",target=/opt/zeta/workspace" + ("" if cls.writable else ",readonly"),
            "-e", "ZETA_ALLOWED_ORIGINS=https://project.test",
        ]
        if not cls.use_default_workspace_settings:
            command += [
                "-e", "ZETA_SCENARIOS_ROOT=/opt/zeta/workspace/" + cls.scenarios.name,
                "-e", "ZETA_RESPONSES_ROOT=/opt/zeta/workspace/__files",
                "-e", "ZETA_MAX_FILE_BYTES=" + str(cls.max_file_bytes),
            ]
        if cls.native_response_files:
            command += ["--mount", "type=bind,source=" + str(cls.responses) + ",target=/home/wiremock/__files,readonly"]
        if cls.creation_umask:
            # Test-only umask: the new scenario can be created but cannot contain mappings.
            command += ["--entrypoint", "/bin/sh", "wiremock/wiremock:3.13.2", "-c",
                        "umask " + cls.creation_umask + '; exec /docker-entrypoint.sh "$@"', "zeta-test"]
        else:
            command += ["wiremock/wiremock:3.13.2"]
        subprocess.run(command, check=True, stdout=subprocess.DEVNULL)
        if cls.writable:
            # Objects created by POST belong to UID 65534. Restore removable
            # fixture permissions before stopping the container and deleting it.
            cls.addClassCleanup(lambda: subprocess.run([
                "docker", "exec", "--user", "0", cls.container, "/bin/chmod", "-R", "a+rwX", "/opt/zeta/workspace/__files",
                *(["/opt/zeta/workspace/" + cls.scenarios.name] if cls.scenarios_writable else []),
            ], check=True, stdout=subprocess.DEVNULL))
        published = subprocess.check_output(["docker", "port", cls.container, "8080/tcp"], text=True).strip()
        cls.base_url = "http://" + published
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            try:
                with urllib.request.urlopen(cls.base_url + "/__admin/mappings", timeout=1) as response:
                    if response.status == 200:
                        return
            except (OSError, urllib.error.URLError):
                time.sleep(.2)
        logs = subprocess.check_output(["docker", "logs", cls.container], text=True, stderr=subprocess.STDOUT)
        raise RuntimeError("WireMock did not start:\n" + logs)

    @classmethod
    def snapshot(cls):
        result = {}
        for path in sorted(cls.workspace.rglob("*")):
            metadata = path.lstat()
            content = (str(path.readlink()) if path.is_symlink() else
                       hashlib.sha256(path.read_bytes()).hexdigest() if stat.S_ISREG(metadata.st_mode) else None)
            result[str(path.relative_to(cls.workspace))] = (metadata.st_mode, metadata.st_size, metadata.st_mtime_ns, content)
        return result

    @classmethod
    def tearDownClass(cls):
        if not cls.writable and cls.before != cls.snapshot():
            raise AssertionError("Read-only API changed fixture files or directories")

    def folder(self, path):
        folder = self.scenarios / path
        folder.mkdir(parents=True)
        # Parents and descendants are controlled by this isolated fixture, not user data.
        for candidate in [folder, *folder.parents]:
            if candidate == self.scenarios:
                break
            candidate.chmod(0o777)
        return folder

    def request(self, route, path=None, query=None, method="GET", body=None):
        if query is None:
            query = "" if path is None else "?" + urllib.parse.urlencode({"path": path})
        url = self.base_url + "/__admin/zeta/api/" + route + query
        data = None if body is None else json.dumps(body).encode("utf-8")
        try:
            response = urllib.request.urlopen(urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            data = response.read().decode("utf-8")
            try:
                data = json.loads(data)
            except json.JSONDecodeError:
                data = {"body": data}
            return response.status, data

    def assert_error(self, route, path, status, code):
        actual, body = self.request(route, path)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertIsInstance(body["error"]["message"], str)
        self.assertNotIn("/opt/", body["error"]["message"])

    @contextmanager
    def links(self):
        targets = {
            self.responses / "link-cases/file": "../../scenarios/team/quote/mappings/tariff.json",
            self.responses / "link-cases/dir": "../../scenarios/team/quote/mappings",
            self.responses / "link-cases/inside": "../payload.xml",
            self.responses / "link-cases/dangling": "missing",
            self.responses / "link-cases/loop": "..",
            self.scenarios / "link-cases/candidate/mappings": "../../../__files",
        }
        parents = {path.parent: path.parent.stat() for path in targets}
        try:
            for path, target in targets.items():
                path.symlink_to(target)
            yield
        finally:
            for path in targets:
                if path.is_symlink():
                    path.unlink()
            # The fixture itself changed these directories, not the API.
            for parent, metadata in parents.items():
                os.utime(parent, ns=(metadata.st_atime_ns, metadata.st_mtime_ns))

    def entry(self, entries, path):
        names = path.split("/")
        for index, name in enumerate(names):
            found = next(entry for entry in entries if entry["name"] == name)
            if index == len(names) - 1:
                return found
            entries = found["children"]



class WorkspaceDefaultsDockerTest(WireMockFixture):
    use_default_workspace_settings = True

    def test_default_roots_and_two_mib_read_limit(self):
        self.assertEqual((200, {"content": self.json_text}),
                         self.request("files/scenarios/content", "team/quote/mappings/tariff.json"))
        self.assertEqual((200, {"content": self.xml_text}),
                         self.request("files/responses/content", "payload.xml"))
        limit = 2097152
        for root, route in [(self.scenarios, "files/scenarios/content"),
                            (self.responses, "files/responses/content")]:
            path = root / "default-limit.txt"
            metadata = root.stat()
            try:
                path.write_bytes(b"a" * limit)
                self.assertEqual((200, {"content": "a" * limit}), self.request(route, path.name))
                path.write_bytes(b"a" * (limit + 1))
                self.assert_error(route, path.name, 413, "FILE_TOO_LARGE")
            finally:
                path.unlink()
                # Restore metadata changed by test fixture setup, not by the read-only API.
                os.utime(root, ns=(metadata.st_atime_ns, metadata.st_mtime_ns))

    def test_default_roots_are_not_created_and_symlinks_are_rejected(self):
        for root, route in [(self.scenarios, "files/scenarios"), (self.responses, "files/responses")]:
            saved = root.with_name(root.name + "-saved")
            root.rename(saved)
            try:
                status, body = self.request(route)
                self.assertEqual(500, status, body)
                self.assertFalse(root.exists(), "missing default roots must not be created")
                root.symlink_to(saved.name, target_is_directory=True)
                self.assert_error(route, None, 403, "FORBIDDEN_PATH")
            finally:
                if root.is_symlink():
                    root.unlink()
                saved.rename(root)


class WorkspaceApiDockerTest(WireMockFixture):
    def test_complete_root_tree_and_scenario_flags(self):
        status, root = self.request("files/scenarios")
        self.assertEqual(200, status, root)
        self.assertFalse(self.entry(root["entries"], "team")["isScenario"])
        self.assertTrue(self.entry(root["entries"], "team/quote")["isScenario"])
        for path in ["team/quote/mappings", "team/quote/mappings/auth", "team/quote/mappings/auth/mappings"]:
            self.assertFalse(self.entry(root["entries"], path)["isScenario"])
        self.assertEqual({"name": "tariff.json", "type": "file"}, self.entry(root["entries"], "team/quote/mappings/tariff.json"))
        status, responses = self.request("files/responses")
        self.assertEqual(200, status, responses)
        self.assertFalse(self.entry(responses["entries"], "template")["isScenario"])
        self.assertEqual([], self.entry(responses["entries"], "template/mappings")["children"])
        self.assertEqual({"name": ".gitkeep", "type": "file"}, self.entry(responses["entries"], ".gitkeep"))
        # Unreadable, oversized and non-UTF8 file CONTENTS must not be opened by a tree request.
        for name in ["private.txt", "large.txt", "invalid.bin", "binary.bin"]:
            self.assertEqual({"name": name, "type": "file"}, self.entry(responses["entries"], name))
        def check_sort(entries):
            self.assertEqual(sorted(entries, key=lambda entry: (entry["type"], entry["name"])), entries)
            for entry in entries:
                self.assertNotIn("content", entry)
                if entry["type"] == "directory":
                    check_sort(entry["children"])
        check_sort(root["entries"])
        check_sort(responses["entries"])

    def test_empty_directory_and_file(self):
        status, tree = self.request("files/responses")
        self.assertEqual(200, status)
        self.assertEqual([], self.entry(tree["entries"], "empty")["children"])
        self.assertEqual((200, {"content": ""}), self.request("files/responses/content", "empty.txt"))

    def test_json_and_xml_preserve_exact_text(self):
        self.assertEqual((200, {"content": self.json_text}), self.request("files/scenarios/content", "team/quote/mappings/tariff.json"))
        self.assertEqual((200, {"content": self.xml_text}), self.request("files/responses/content", "payload.xml"))

    def test_path_encoding_is_decoded_exactly_once(self):
        self.assertEqual((200, {"content": "literal"}), self.request("files/responses/content", "space + name.txt"))
        self.assertEqual((200, {"content": "encoded-name"}), self.request("files/responses/content", "%2e%2e"))

    def test_absolute_and_parent_paths_are_rejected(self):
        for path in ["../scenarios", "empty/../payload.xml", "/etc/passwd", "C:/file", "C:\\file", "a\\b", "a\x00b"]:
            with self.subTest(path=path):
                self.assert_error("files/responses", path, 400, "INVALID_REQUEST")
                self.assert_error("files/responses/content", path, 400, "INVALID_PATH")

    def test_missing_files_and_wrong_types(self):
        self.assert_error("files/responses/content", "missing", 404, "NOT_FOUND")
        self.assert_error("files/responses/content", "empty", 400, "NOT_FILE")
        self.assert_error("files/responses/content", "payload.xml/child", 400, "NOT_DIRECTORY")
        self.assert_error("files/responses/content", "", 400, "INVALID_PATH")
        self.assert_error("files/responses/content", None, 400, "INVALID_PATH")

    def test_links_and_recursive_loop_are_rejected_without_partial_tree(self):
        with self.links():
            for path in ["link-cases/file", "link-cases/dir/tariff.json", "link-cases/inside", "link-cases/dangling", "link-cases/loop/payload.xml"]:
                with self.subTest(path=path):
                    self.assert_error("files/responses/content", path, 403, "FORBIDDEN_PATH")
            for route in ["files/responses", "files/scenarios"]:
                status, body = self.request(route)
                self.assertEqual(403, status, body)
                self.assertEqual("FORBIDDEN_PATH", body["error"]["code"])
                self.assertNotIn("entries", body)

    def test_byte_limit_and_binary_detection(self):
        self.assertEqual((200, {"content": "x" * 256}), self.request("files/responses/content", "limit.txt"))
        self.assert_error("files/responses/content", "large.txt", 413, "FILE_TOO_LARGE")
        self.assert_error("files/responses/content", "invalid.bin", 415, "UNSUPPORTED_TEXT")
        self.assert_error("files/responses/content", "binary.bin", 415, "UNSUPPORTED_TEXT")

    def test_access_errors_are_not_empty_successes(self):
        self.assert_error("files/responses/content", "private.txt", 403, "ACCESS_DENIED")
        directory = self.responses / "private-dir"
        directory.chmod(0o700)
        try:
            self.assert_error("files/responses", None, 403, "ACCESS_DENIED")
        finally:
            directory.chmod(0o755)

    def test_invalid_parameters_and_old_routes(self):
        for query in ["?path=", "?path=empty", "?path=a&path=b", "?scope=responses"]:
            status, body = self.request("files/responses", query=query)
            self.assertEqual(400, status)
            self.assertEqual("INVALID_REQUEST", body["error"]["code"])
        self.assertEqual(404, self.request("files", query="?scope=responses")[0])
        self.assertEqual(404, self.request("files/unknown")[0])
        self.assertEqual(404, self.request("files/responses/tree")[0])

    def test_unimplemented_write_methods_are_rejected(self):
        for method in ["POST", "PATCH", "DELETE"]:
            self.assertGreaterEqual(self.request("files/responses/content", "payload.xml", method=method)[0], 400)

    def test_no_mappings_or_service_journal_entries_are_created(self):
        for endpoint, key in [("mappings", "mappings"), ("requests", "requests")]:
            with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                self.assertEqual([], json.load(response)[key])


    def test_read_only_mount_rejects_put_without_damage(self):
        status, body = self.request("files/responses/content", method="PUT", body={"path": "readonly-mount.txt", "content": "new"})
        self.assertEqual(500, status, body)
        self.assertEqual("IO_ERROR", body["error"]["code"])
        self.assertEqual(b"original read-only mount", (self.responses / "readonly-mount.txt").read_bytes())

    def test_read_only_mount_rejects_post_without_partial_objects(self):
        for kind, status, code in [("file", 500, "IO_ERROR"), ("directory", 500, "IO_ERROR")]:
            path = "readonly-create-parent/new-" + kind
            actual, body = self.request("files/responses", method="POST", body={"path": path, "type": kind})
            self.assertEqual(status, actual, body)
            self.assertEqual(code, body["error"]["code"])
            self.assertFalse((self.responses / path).exists())


    def test_read_only_mount_rejects_patch_without_changing_the_source(self):
        source = self.responses / "readonly-mount.txt"
        before = source.stat()
        actual, body = self.request("files/responses", method="PATCH",
                                    body={"path": "readonly-mount.txt", "newName": "renamed.txt"})
        self.assertEqual(500, actual, body)
        self.assertEqual("IO_ERROR", body["error"]["code"])
        self.assertEqual(before.st_ino, source.stat().st_ino)
        self.assertEqual(b"original read-only mount", source.read_bytes())
        self.assertFalse((self.responses / "renamed.txt").exists())


    def test_read_only_mount_rejects_delete_without_changing_the_workspace(self):
        for path, status, code in [("readonly-mount.txt", 403, "ACCESS_DENIED"),
                                   ("empty", 403, "ACCESS_DENIED"), ("template", 403, "ACCESS_DENIED"),
                                   ("readonly-create-parent/delete.txt", 500, "IO_ERROR")]:
            actual, body = self.request("files/responses", path, method="DELETE")
            self.assertEqual(status, actual, body)
            self.assertEqual(code, body["error"]["code"])
        self.assertEqual(self.before, self.snapshot())


    def test_scenario_delete_read_only_mount_preserves_the_workspace(self):
        before = self.snapshot()
        for path, expected, code in [("readonly-create-parent", 403, "ACCESS_DENIED"),
                                     ("readonly-create-parent/delete.txt", 500, "IO_ERROR")]:
            status, body = self.request("files/scenarios", path, method="DELETE")
            self.assertEqual(expected, status, body)
            self.assertEqual(code, body["error"]["code"])
        self.assertEqual(before, self.snapshot())

    def test_scenario_patch_read_only_mount_preserves_the_source(self):
        before = self.snapshot()
        status, body = self.request("files/scenarios", method="PATCH", body={"path": "readonly-create-parent", "newName": "readonly-renamed"})
        self.assertEqual(403, status, body)
        self.assertEqual("ACCESS_DENIED", body["error"]["code"])
        self.assertEqual(before, self.snapshot())

    def test_scenario_post_read_only_mount_rejects_all_types_without_creating_objects(self):
        for kind in ["file", "directory", "scenario"]:
            path = "readonly-create-parent/new-" + kind
            status, body = self.request("files/scenarios", method="POST", body={"path": path, "type": kind})
            self.assertEqual(500, status, body)
            self.assertEqual("IO_ERROR", body["error"]["code"])
            self.assertFalse((self.scenarios / path).exists())
        self.assertEqual(self.before, self.snapshot())


    def test_scenario_put_read_only_mount_preserves_existing_file(self):
        before = self.snapshot()
        status, error = self.request("files/scenarios/content", method="PUT",
                                     body={"path": "readonly-create-parent/delete.txt", "content": "new"})
        self.assertEqual(500, status, error)
        self.assertEqual("IO_ERROR", error["error"]["code"])
        self.assertEqual(before, self.snapshot())


class ResponseSaveDockerTest(WireMockFixture):
    writable = True

    def put(self, path, content):
        return self.request("files/responses/content", method="PUT", body={"path": path, "content": content})

    def create(self, path, kind):
        return self.request("files/responses", method="POST", body={"path": path, "type": kind})

    def rename(self, path, new_name):
        return self.request("files/responses", method="PATCH", body={"path": path, "newName": new_name})

    def assert_rename_error(self, path, new_name, status, code):
        actual, body = self.rename(path, new_name)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_patch_renames_root_and_nested_files_without_changing_bytes(self):
        for prefix, new_name, content in [("", "space + \u043d\u043e\u0432\u044b\u0439.xml", self.xml_text.encode("utf-8")),
                                          ("save/", "%2e%2e-renamed", b"\x00\xffbinary\r\n")]:
            path = prefix + "patch-old.xml"
            source = self.responses / path
            source.write_bytes(content)
            before = source.stat()
            renamed = prefix + new_name
            self.assertEqual((200, {"path": renamed}), self.rename(path, new_name))
            self.assertFalse(source.exists())
            self.assertEqual(content, (self.responses / renamed).read_bytes())
            self.assertEqual(before.st_ino, (self.responses / renamed).stat().st_ino)
            self.assertEqual(before.st_mode, (self.responses / renamed).stat().st_mode)
            self.assertEqual(before.st_mtime_ns, (self.responses / renamed).stat().st_mtime_ns)
            self.assert_error("files/responses/content", path, 404, "NOT_FOUND")
            status, tree = self.request("files/responses")
            self.assertEqual(200, status, tree)
            self.assertEqual({"name": new_name, "type": "file"}, self.entry(tree["entries"], renamed))
            with self.assertRaises(StopIteration):
                self.entry(tree["entries"], path)

    def test_patch_renames_empty_and_nested_nonempty_directories(self):
        self.assertEqual(201, self.create("patch-empty", "directory")[0])
        self.assertEqual((200, {"path": "patch-empty-new"}), self.rename("patch-empty", "patch-empty-new"))
        self.assertEqual([], list((self.responses / "patch-empty-new").iterdir()))
        for path in ["save/patch-old", "save/patch-old/deep", "save/patch-old/deep/empty"]:
            self.assertEqual(201, self.create(path, "directory")[0])
        old_path = "save/patch-old/deep/body.xml"
        self.assertEqual(201, self.create(old_path, "file")[0])
        self.assertEqual(200, self.put(old_path, self.xml_text)[0])
        before = (self.responses / "save/patch-old").stat()
        child_before = (self.responses / old_path).stat()
        self.assertEqual((200, {"path": "save/patch-new"}), self.rename("save/patch-old", "patch-new"))
        self.assertFalse((self.responses / "save/patch-old").exists())
        self.assertTrue((self.responses / "save/patch-new/deep/empty").is_dir())
        self.assertEqual(before.st_ino, (self.responses / "save/patch-new").stat().st_ino)
        new_path = "save/patch-new/deep/body.xml"
        self.assertEqual(child_before.st_ino, (self.responses / new_path).stat().st_ino)
        self.assertEqual(self.xml_text.encode("utf-8"), (self.responses / new_path).read_bytes())
        self.assertEqual((200, {"content": self.xml_text}), self.request("files/responses/content", new_path))
        self.assert_error("files/responses/content", old_path, 404, "NOT_FOUND")
        status, tree = self.request("files/responses")
        self.assertEqual(200, status, tree)
        self.assertEqual({"name": "empty", "type": "directory", "isScenario": False, "children": []},
                         self.entry(tree["entries"], "save/patch-new/deep/empty"))
        with self.assertRaises(StopIteration):
            self.entry(tree["entries"], "save/patch-old")

    def test_patch_conflicts_and_missing_sources_leave_the_entire_workspace_unchanged(self):
        for path, kind in [("patch-source", "file"), ("patch-target", "file"),
                           ("patch-source-dir", "directory"), ("patch-target-dir", "directory")]:
            self.assertEqual(201, self.create(path, kind)[0])
        self.assertEqual(200, self.put("patch-source", "source bytes\r\n")[0])
        self.assertEqual(200, self.put("patch-target", "target bytes\r\n")[0])
        for parent in ["patch-source-dir", "patch-target-dir"]:
            self.assertEqual(201, self.create(parent + "/child", "file")[0])
            self.assertEqual(200, self.put(parent + "/child", parent)[0])
        before = self.snapshot()
        keys = {p: (self.responses / p).stat().st_ino for p in ["patch-source", "patch-target", "patch-source-dir", "patch-target-dir"]}
        for path in ["patch-source", "patch-source-dir"]:
            for name in ["patch-target", "patch-target-dir", path]:
                self.assert_rename_error(path, name, 409, "ALREADY_EXISTS")
        for path in ["patch-missing", "patch-missing/child"]:
            self.assert_rename_error(path, "new", 404, "NOT_FOUND")
        self.assert_rename_error("patch-source/child", "new", 400, "NOT_DIRECTORY")
        self.assertEqual(before, self.snapshot())
        self.assertEqual(keys, {p: (self.responses / p).stat().st_ino for p in keys})

    def test_patch_rejects_root_unsafe_paths_and_names_that_request_a_move(self):
        self.assertEqual(201, self.create("patch-invalid-source", "file")[0])
        for path in ["", ".", "..", "./", "../scenarios/new", "/tmp/new", "C:/new", "a\\b", "a\x00b", "a\nb", "a//b", "a/./b", "a/", "   "]:
            self.assert_rename_error(path, "new", 400, "INVALID_PATH")
        for name in ["", " ", ".", "..", "../new", "save/new", "/tmp/new", "C:new", "a\\b", "a\x00b", "a\nb"]:
            self.assert_rename_error("patch-invalid-source", name, 400, "INVALID_PATH")
        self.assertTrue((self.responses / "patch-invalid-source").is_file())
        self.assertFalse((self.responses / "new").exists())

    def test_patch_rejects_malformed_bodies_and_query_parameters(self):
        before = self.snapshot()
        for body in [None, {}, [], {"path": "payload.xml"}, {"path": 1, "newName": "new"},
                     {"path": "payload.xml", "newName": None}, {"path": "payload.xml", "newName": []},
                     {"path": "payload.xml", "newName": "new", "type": "file"}]:
            status, response = self.request("files/responses", method="PATCH", body=body)
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        for query in ["?path=payload.xml", "?scope=responses"]:
            status, response = self.request("files/responses", method="PATCH", query=query,
                                            body={"path": "payload.xml", "newName": "new"})
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        self.assertEqual(before, self.snapshot())

    def test_patch_rejects_existing_source_parent_and_destination_links(self):
        source = self.responses / "link-cases/patch-source"
        source.write_bytes(b"keep source")
        try:
            with self.links():
                before = self.snapshot()
                for path in ["link-cases/file", "link-cases/dangling", "link-cases/inside", "link-cases/dir/tariff.json", "link-cases/loop/payload.xml"]:
                    self.assert_rename_error(path, "new", 403, "FORBIDDEN_PATH")
                for name in ["file", "dangling", "inside", "dir", "loop"]:
                    self.assert_rename_error("link-cases/patch-source", name, 403, "FORBIDDEN_PATH")
                self.assertEqual(before, self.snapshot())
        finally:
            source.unlink()

    def test_patch_access_denied_keeps_source_inode_bytes_and_siblings(self):
        for path, status, code in [("save/locked/body.txt", 403, "ACCESS_DENIED"),
                                   ("save/sticky/body.txt", 500, "IO_ERROR")]:
            source = self.responses / path
            before = self.snapshot()
            inode = source.stat().st_ino
            actual, body = self.rename(path, "renamed.txt")
            self.assertEqual(status, actual, body)
            self.assertEqual(code, body["error"]["code"])
            self.assertEqual(before, self.snapshot())
            self.assertEqual(inode, source.stat().st_ino)
            self.assertEqual(b"original\r\n", source.read_bytes())
            self.assertFalse(source.with_name("renamed.txt").exists())

    def test_patch_renamed_file_supports_get_and_put_at_the_new_path(self):
        self.assertEqual(201, self.create("patch-edit-old.xml", "file")[0])
        self.assertEqual(200, self.put("patch-edit-old.xml", self.xml_text)[0])
        self.assertEqual((200, {"path": "patch-edit-new.xml"}), self.rename("patch-edit-old.xml", "patch-edit-new.xml"))
        self.assertEqual((200, {"content": self.xml_text}), self.request("files/responses/content", "patch-edit-new.xml"))
        text = "\ufeff<new>\u0414\u0430</new>\r\n"
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put("patch-edit-new.xml", text))
        self.assertEqual((200, {"content": text}), self.request("files/responses/content", "patch-edit-new.xml"))
        self.assertEqual(text.encode("utf-8"), (self.responses / "patch-edit-new.xml").read_bytes())
        self.assert_error("files/responses/content", "patch-edit-old.xml", 404, "NOT_FOUND")
        status, body = self.put("patch-edit-old.xml", "must not recreate")
        self.assertEqual(404, status, body)
        self.assertFalse((self.responses / "patch-edit-old.xml").exists())

    def delete(self, path):
        return self.request("files/responses", path, method="DELETE")

    def assert_delete_error(self, path, status, code):
        actual, body = self.delete(path)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_delete_files_at_root_and_nested_paths_updates_tree_and_content_gets(self):
        sibling = self.responses / "delete-keep.txt"
        sibling.write_bytes(b"keep sibling")
        sibling_before = sibling.stat()
        for path, content in [("delete-root.xml", self.xml_text.encode("utf-8")),
                              ("save/delete space + \u0444\u0430\u0439\u043b.bin", b"\x00\xff" * 200),
                              ("delete-%2e%2e", b"literal percent")]:
            source = self.responses / path
            source.write_bytes(content)
            self.assertEqual((204, {"body": ""}), self.delete(path))
            self.assertFalse(source.exists())
            self.assert_error("files/responses/content", path, 404, "NOT_FOUND")
            status, tree = self.request("files/responses")
            self.assertEqual(200, status, tree)
            with self.assertRaises(StopIteration):
                self.entry(tree["entries"], path)
            self.assert_delete_error(path, 404, "NOT_FOUND")
        self.assertEqual(b"keep sibling", sibling.read_bytes())
        self.assertEqual(sibling_before.st_ino, sibling.stat().st_ino)
        self.assertEqual(sibling_before.st_mtime_ns, sibling.stat().st_mtime_ns)
        self.assertTrue((self.responses / "save").is_dir())

    def test_delete_empty_and_deep_nonempty_directories_preserves_objects_outside_target(self):
        for path in ["delete-empty", "delete-parent", "delete-parent/target", "delete-parent/target/a",
                     "delete-parent/target/a/b", "delete-parent/target/a/b/empty", "delete-parent/target/other"]:
            self.assertEqual(201, self.create(path, "directory")[0])
        for path in ["delete-parent/target/root.xml", "delete-parent/target/a/b/body.xml", "delete-parent/target/other/file.txt"]:
            self.assertEqual(201, self.create(path, "file")[0])
            self.assertEqual(200, self.put(path, self.xml_text)[0])
        self.assertEqual(201, self.create("delete-parent/keep", "file")[0])
        self.assertEqual(200, self.put("delete-parent/keep", "keep bytes")[0])
        before = self.snapshot()
        self.assertEqual((204, {"body": ""}), self.delete("delete-empty"))
        self.assertEqual((204, {"body": ""}), self.delete("delete-parent/target"))
        after = self.snapshot()
        for key, value in before.items():
            if key.startswith("__files/delete-empty") or key.startswith("__files/delete-parent/target"):
                self.assertNotIn(key, after)
            elif key not in ["__files", "__files/delete-parent"]:
                self.assertEqual(value, after[key], key)
        self.assertEqual((200, {"content": "keep bytes"}), self.request("files/responses/content", "delete-parent/keep"))
        self.assert_error("files/responses/content", "delete-parent/target/a/b/body.xml", 404, "NOT_FOUND")
        status, tree = self.request("files/responses")
        self.assertEqual(200, status, tree)
        self.assertEqual([{"name": "keep", "type": "file"}], self.entry(tree["entries"], "delete-parent")["children"])

    def test_delete_rejects_missing_objects_roots_and_invalid_paths(self):
        before = self.snapshot()
        for path in ["delete-missing", "delete-missing/child"]:
            self.assert_delete_error(path, 404, "NOT_FOUND")
        self.assert_delete_error("payload.xml/child", 400, "NOT_DIRECTORY")
        for path in ["", ".", "..", "./", "../scenarios", "/tmp/outside", "C:/file", "a\\b", "a\x00b", "a\nb", "a//b", "a/./b", "a/", "   "]:
            self.assert_delete_error(path, 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())
        self.assertTrue(self.responses.is_dir())

    def test_delete_rejects_missing_repeated_legacy_parameters_and_bodies(self):
        before = self.snapshot()
        for query in ["", "?path=payload.xml&path=empty", "?scope=responses&path=payload.xml"]:
            status, body = self.request("files/responses", method="DELETE", query=query)
            self.assertEqual(400, status, body)
            self.assertEqual("INVALID_REQUEST", body["error"]["code"])
        for payload in [{}, {"path": "payload.xml"}, []]:
            status, body = self.request("files/responses", "payload.xml", method="DELETE", body=payload)
            self.assertEqual(400, status, body)
            self.assertEqual("INVALID_REQUEST", body["error"]["code"])
        self.assertEqual(before, self.snapshot())

    def test_delete_refuses_existing_links_in_paths_and_inside_the_target_before_deleting(self):
        with self.links():
            before = self.snapshot()
            for path in ["link-cases/file", "link-cases/dir", "link-cases/inside", "link-cases/dangling",
                         "link-cases/dir/tariff.json", "link-cases/loop/payload.xml", "link-cases"]:
                self.assert_delete_error(path, 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
        target = self.responses / "delete-links"
        (target / "deep").mkdir(parents=True)
        for folder in [target, target / "deep"]:
            folder.chmod(0o777)
        (target / "first.txt").write_bytes(b"must survive preflight")
        (target / "deep/keep.xml").write_bytes(self.xml_text.encode("utf-8"))
        link = target / "deep/link"
        for destination in [self.scenarios, self.responses / "delete-links", self.responses / "does-not-exist"]:
            link.symlink_to(destination)
            before = self.snapshot()
            self.assert_delete_error("delete-links", 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
            link.unlink()

    def test_delete_preflight_rejects_access_errors_before_removing_ordinary_files(self):
        target = self.responses / "delete-denied"
        (target / "locked").mkdir(parents=True)
        target.chmod(0o777)
        (target / "first.txt").write_bytes(b"keep first")
        (target / "locked/body.txt").write_bytes(b"keep locked")
        (target / "locked").chmod(0o555)
        before = self.snapshot()
        self.assert_delete_error("delete-denied", 403, "ACCESS_DENIED")
        self.assertEqual(before, self.snapshot())
        for path, status, code in [("save/locked/body.txt", 403, "ACCESS_DENIED"),
                                   ("save/sticky/body.txt", 500, "IO_ERROR")]:
            before = self.snapshot()
            self.assert_delete_error(path, status, code)
            self.assertEqual(before, self.snapshot())

    def test_delete_reports_io_errors_after_preflight_without_promising_rollback(self):
        target = self.responses / "delete-io-error"
        (target / "sticky").mkdir(parents=True)
        target.chmod(0o777)
        (target / "first.txt").write_bytes(b"may already be deleted")
        (target / "sticky/blocked.txt").write_bytes(b"cannot unlink another owner in sticky dir")
        (target / "sticky").chmod(0o1777)
        outside = self.responses / "delete-io-outside.txt"
        outside.write_bytes(b"outside must survive")
        before = outside.stat()
        self.assert_delete_error("delete-io-error", 500, "IO_ERROR")
        self.assertTrue(target.is_dir())
        self.assertEqual(b"cannot unlink another owner in sticky dir", (target / "sticky/blocked.txt").read_bytes())
        self.assertEqual(b"outside must survive", outside.read_bytes())
        self.assertEqual(before.st_ino, outside.stat().st_ino)
        # first.txt may or may not have been removed before the error; neither rollback nor traversal order is promised.

    def test_delete_preserves_json_installed_mappings_body_file_name_scenario_states_and_journal(self):
        for path, kind in [("delete-mapping-dir", "directory"), ("delete-mapping-dir/body.xml", "file"),
                           ("delete-mapping-dir/other.xml", "file")]:
            self.assertEqual(201, self.create(path, kind)[0])
        self.assertEqual(200, self.put("delete-mapping-dir/body.xml", "<r/>\r\n")[0])
        mapping_id = str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/delete-probe"},
                   "response": {"status": 200, "bodyFileName": "delete-mapping-dir/body.xml"}}
        mapping_file = self.scenarios / "team/quote/mappings/delete-reference.json"
        mapping_file.write_text(json.dumps(mapping, indent=2) + "\n")
        before_file = mapping_file.read_bytes()
        before_scenarios = {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")}
        url = self.base_url + "/__admin/mappings"
        with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(mapping).encode(),
                                    method="POST", headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
            pass
        try:
            def native(endpoint):
                with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                    return json.load(response)
            before_mapping = native("mappings")
            before_journal = native("requests")
            before_states = native("scenarios")
            self.assertEqual((204, {"body": ""}), self.delete("delete-mapping-dir/body.xml"))
            self.assertEqual((204, {"body": ""}), self.delete("delete-mapping-dir"))
            self.assertEqual(before_file, mapping_file.read_bytes())
            self.assertEqual(before_scenarios, {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")})
            self.assertEqual(before_mapping, native("mappings"))
            self.assertEqual(before_journal, native("requests"))
            self.assertEqual(before_states, native("scenarios"))
            self.assert_error("files/responses/content", "delete-mapping-dir/body.xml", 404, "NOT_FOUND")
        finally:
            mapping_file.unlink()
            with urllib.request.urlopen(urllib.request.Request(url + "/" + mapping_id, method="DELETE"), timeout=5):
                pass

    def assert_create_error(self, path, kind, status, code):
        actual, body = self.create(path, kind)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def assert_save_error(self, path, content, status, code):
        actual, body = self.put(path, content)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_post_creates_empty_files_at_root_and_in_existing_directory(self):
        for path in ["post-root.json", "save/post-nested.xml"]:
            self.assertEqual((201, {"path": path, "type": "file"}), self.create(path, "file"))
            self.assertEqual(b"", (self.responses / path).read_bytes())
            self.assertEqual((200, {"content": ""}), self.request("files/responses/content", path))
            status, tree = self.request("files/responses")
            self.assertEqual(200, status)
            self.assertEqual({"name": Path(path).name, "type": "file"}, self.entry(tree["entries"], path))

    def test_post_creates_empty_directories_in_root_and_existing_directory(self):
        for path in ["post-empty", "save/post-empty"]:
            self.assertEqual((201, {"path": path, "type": "directory"}), self.create(path, "directory"))
            self.assertTrue((self.responses / path).is_dir())
            self.assertEqual([], list((self.responses / path).iterdir()))
            status, tree = self.request("files/responses")
            self.assertEqual(200, status)
            self.assertEqual({"name": Path(path).name, "type": "directory", "isScenario": False, "children": []},
                             self.entry(tree["entries"], path))

    def test_post_conflicts_preserve_existing_file_directory_and_children(self):
        file = self.responses / "payload.xml"
        folder = self.responses / "template"
        before = file.read_bytes()
        file_inode, folder_inode = file.stat().st_ino, folder.stat().st_ino
        for kind in ["file", "directory"]:
            for path in ["payload.xml", "template"]:
                self.assert_create_error(path, kind, 409, "ALREADY_EXISTS")
        self.assertEqual(before, file.read_bytes())
        self.assertEqual(file_inode, file.stat().st_ino)
        self.assertEqual(folder_inode, folder.stat().st_ino)
        self.assertTrue((folder / "mappings").is_dir())

    def test_post_missing_or_non_directory_parent_leaves_no_partial_objects(self):
        for kind in ["file", "directory"]:
            self.assert_create_error("post-missing/child", kind, 404, "NOT_FOUND")
            self.assertFalse((self.responses / "post-missing").exists())
            self.assert_create_error("payload.xml/child", kind, 400, "NOT_DIRECTORY")

    def test_post_invalid_paths_and_request_bodies_are_rejected(self):
        for kind in ["file", "directory"]:
            for path in ["", ".", "..", "../scenarios/new", "/tmp/new", "C:/new", "a\\b", "a\x00b", "a\nb", "a//b", "a/./b", "a/", "   "]:
                self.assert_create_error(path, kind, 400, "INVALID_PATH")
        for body in [None, {}, [], {"path": "post-invalid"}, {"path": 1, "type": "file"},
                     {"path": "post-invalid", "type": None}, {"path": "post-invalid", "type": "scenario"},
                     {"path": "post-invalid", "type": "other"}, {"path": "post-invalid", "type": "file", "content": "x"}]:
            status, response = self.request("files/responses", method="POST", body=body)
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        self.assertFalse((self.responses / "post-invalid").exists())

    def test_post_refuses_symlinks_without_creating_in_their_targets(self):
        before = (self.responses / "payload.xml").read_bytes()
        with self.links():
            for kind in ["file", "directory"]:
                for path in ["link-cases/file", "link-cases/dangling", "link-cases/inside", "link-cases/dir/new", "link-cases/loop/new"]:
                    self.assert_create_error(path, kind, 403, "FORBIDDEN_PATH")
            self.assertFalse((self.responses / "new").exists())
            self.assertFalse((self.scenarios / "team/quote/mappings/new").exists())
        self.assertEqual(before, (self.responses / "payload.xml").read_bytes())

    def test_post_access_denied_does_not_change_the_parent_contents(self):
        for parent in ["private-dir", "save/locked"]:
            before = sorted(path.name for path in (self.responses / parent).iterdir())
            for kind in ["file", "directory"]:
                self.assert_create_error(parent + "/post-denied-" + kind, kind, 403, "ACCESS_DENIED")
            self.assertEqual(before, sorted(path.name for path in (self.responses / parent).iterdir()))

    def test_post_names_are_literal_json_strings_not_shell_or_url_syntax(self):
        self.assertEqual(201, self.create("post-names", "directory")[0])
        for kind, name in [("file", "space + \u0444\u0430\u0439\u043b.txt"), ("directory", "$(touch injected)"),
                           ("file", "%2e%2e"), ("directory", "--flag")]:
            path = "post-names/" + name
            self.assertEqual((201, {"path": path, "type": kind}), self.create(path, kind))
            self.assertTrue((self.responses / path).exists())
        self.assertFalse((self.responses / "post-names/injected").exists())

    def test_post_created_file_supports_the_unchanged_put_and_get_contract(self):
        path = "post-edit.xml"
        self.assertEqual(201, self.create(path, "file")[0])
        text = "\ufeff<r>\u041f\u0440\u0438\u0432\u0435\u0442</r>\r\n"
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put(path, text))
        self.assertEqual((200, {"content": text}), self.request("files/responses/content", path))
        self.assertEqual(text.encode("utf-8"), (self.responses / path).read_bytes())

    def test_save_xml_json_and_plain_text_then_read(self):
        for path, text in [("save/body.xml", "<response>OK</response>"),
                           ("save/body.json", '{ "value":  42 }\r\n'),
                           ("save/body.txt", "plain text\n"),
                           ("save/body.json", "{invalid json"), ("save/body.xml", "<unclosed")]:
            with self.subTest(path=path, text=text):
                self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put(path, text))
                self.assertEqual(text.encode("utf-8"), (self.responses / path).read_bytes())
                self.assertEqual((200, {"content": text}), self.request("files/responses/content", path))

    def test_utf8_bom_emoji_and_mixed_line_endings_are_exact(self):
        text = "\ufeff\u041f\u0440\u0438\u0432\u0435\u0442 \U0001f680\r\n\tsecond\nthird\rlast\r\n"
        self.assertEqual(200, self.put("save/body.txt", text)[0])
        self.assertEqual(text.encode("utf-8"), (self.responses / "save/body.txt").read_bytes())
        self.assertEqual((200, {"content": text}), self.request("files/responses/content", "save/body.txt"))

    def test_save_empty_file(self):
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put("save/body.txt", ""))
        self.assertEqual(b"", (self.responses / "save/body.txt").read_bytes())
        self.assertEqual((200, {"content": ""}), self.request("files/responses/content", "save/body.txt"))

    def test_missing_paths_wrong_types_and_unsafe_paths_do_not_create_files(self):
        for path in ["save/missing.txt", "save/missing/child.txt"]:
            self.assert_save_error(path, "new", 404, "NOT_FOUND")
            self.assertFalse((self.responses / path).exists())
        for path in ["", "../scenarios", "/etc/passwd", "C:/file", "a\\b", "a\x00b", "save/../payload.xml"]:
            self.assert_save_error(path, "new", 400, "INVALID_PATH")
        self.assert_save_error("save", "new", 400, "NOT_FILE")
        self.assert_save_error("save/body.txt/child", "new", 400, "NOT_DIRECTORY")
        # The JSON body path is literal, not URL-decoded a second time.
        for path in ["save/space + name.txt", "save/%2e%2e"]:
            self.assertEqual(200, self.put(path, "literal")[0])
            self.assertEqual((200, {"content": "literal"}), self.request("files/responses/content", path))

    def test_links_are_rejected_and_targets_unchanged(self):
        before = (self.responses / "payload.xml").read_bytes()
        mapping = self.scenarios / "team/quote/mappings/tariff.json"
        original_mapping = mapping.read_bytes()
        with self.links():
            for path in ["link-cases/file", "link-cases/dir/tariff.json", "link-cases/inside", "link-cases/dangling"]:
                self.assert_save_error(path, "new", 403, "FORBIDDEN_PATH")
        self.assertEqual(before, (self.responses / "payload.xml").read_bytes())
        self.assertEqual(original_mapping, mapping.read_bytes())

    def test_full_tree_refresh_reads_added_and_removed_nested_files(self):
        folder = self.responses / "save/new/deep"
        folder.mkdir(parents=True)
        file = folder / "fresh.bin"
        file.write_bytes(b"\x00\xff")
        try:
            status, body = self.request("files/responses")
            self.assertEqual(200, status, body)
            self.assertEqual({"name": "fresh.bin", "type": "file"}, self.entry(body["entries"], "save/new/deep/fresh.bin"))
            file.unlink()
            status, body = self.request("files/responses")
            self.assertEqual(200, status, body)
            self.assertEqual([], self.entry(body["entries"], "save/new/deep")["children"])
        finally:
            if file.exists(): file.unlink()
            folder.rmdir()
            folder.parent.rmdir()

    def test_utf8_size_boundary_and_invalid_text_preserve_previous_bytes(self):
        path = "save/body.txt"
        text = "\u0436" * 128
        self.assertEqual(200, self.put(path, text)[0])
        for content, status, code in [("\u0436" * 129, 413, "FILE_TOO_LARGE"),
                                      ("x" * 257, 413, "FILE_TOO_LARGE"),
                                      ("a\x00b", 415, "UNSUPPORTED_TEXT"), ("\ud800", 415, "UNSUPPORTED_TEXT")]:
            self.assert_save_error(path, content, status, code)
            self.assertEqual(text.encode("utf-8"), (self.responses / path).read_bytes())
        self.assertEqual([], list((self.responses / "save").glob(".zeta-*.tmp")))

    def test_write_and_final_replace_failures_preserve_original_and_clean_temporary_file(self):
        self.assert_save_error("save/private.txt", "new", 403, "ACCESS_DENIED")
        self.assertEqual(b"private", (self.responses / "save/private.txt").read_bytes())
        self.assert_save_error("save/locked/body.txt", "new", 403, "ACCESS_DENIED")
        self.assertEqual(b"original\r\n", (self.responses / "save/locked/body.txt").read_bytes())
        folder = self.responses / "save/sticky"
        original = (folder / "body.txt").stat()
        before = folder.stat().st_mtime_ns
        # UID 65534 can create/delete its own temporary file in this 1777 directory,
        # but cannot rename it over the root-owned target, even though that file is writable.
        self.assert_save_error("save/sticky/body.txt", "new", 500, "IO_ERROR")
        self.assertNotEqual(before, folder.stat().st_mtime_ns)
        self.assertEqual(["body.txt"], sorted(path.name for path in folder.iterdir()))
        self.assertEqual(b"original\r\n", (folder / "body.txt").read_bytes())
        self.assertEqual(original.st_ino, (folder / "body.txt").stat().st_ino)

    def test_malformed_put_and_denied_scenario_save_are_rejected(self):
        before = (self.responses / "save/body.txt").read_bytes()
        for body in [None, {}, [], {"path": "save/body.txt"}, {"path": 1, "content": "new"},
                     {"path": "save/body.txt", "content": None}, {"path": "save/body.txt", "content": "new", "scope": "responses"}]:
            status, response = self.request("files/responses/content", method="PUT", body=body)
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        self.assertEqual(before, (self.responses / "save/body.txt").read_bytes())
        status, error = self.request("files/scenarios/content", method="PUT",
                                     body={"path": "team/quote/mappings/tariff.json", "content": "{}"})
        self.assertEqual(403, status, error)
        self.assertEqual("ACCESS_DENIED", error["error"]["code"])

    def test_patch_preserves_json_mapping_installed_mapping_body_file_name_scenarios_and_journal(self):
        for path, kind in [("patch-mapping-dir", "directory"), ("patch-mapping-dir/body.xml", "file")]:
            self.assertEqual(201, self.create(path, kind)[0])
        self.assertEqual(200, self.put("patch-mapping-dir/body.xml", "<r/>\r\n")[0])
        mapping_id = str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/patch-probe"},
                   "response": {"status": 200, "bodyFileName": "patch-mapping-dir/body.xml"}}
        mapping_file = self.scenarios / "team/quote/mappings/patch-reference.json"
        mapping_file.write_text(json.dumps(mapping, indent=2) + "\n")
        before_file = mapping_file.read_bytes()
        before_scenarios = {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")}
        url = self.base_url + "/__admin/mappings"
        with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(mapping).encode(),
                                    method="POST", headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
            pass
        try:
            def native(endpoint):
                with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                    return json.load(response)
            before_mapping = native("mappings")
            before_journal = native("requests")
            before_states = native("scenarios")
            self.assertEqual((200, {"path": "patch-mapping-dir/success.xml"}),
                             self.rename("patch-mapping-dir/body.xml", "success.xml"))
            self.assertEqual((200, {"path": "patch-mapping-renamed"}),
                             self.rename("patch-mapping-dir", "patch-mapping-renamed"))
            self.assertEqual(before_file, mapping_file.read_bytes())
            self.assertEqual(before_scenarios, {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")})
            self.assertEqual(before_mapping, native("mappings"))
            self.assertEqual(before_journal, native("requests"))
            self.assertEqual(before_states, native("scenarios"))
            self.assertEqual((200, {"content": "<r/>\r\n"}), self.request("files/responses/content", "patch-mapping-renamed/success.xml"))
        finally:
            mapping_file.unlink()
            with urllib.request.urlopen(urllib.request.Request(url + "/" + mapping_id, method="DELETE"), timeout=5):
                pass

    def test_put_and_post_preserve_installed_mapping_body_file_name_and_journal(self):
        mapping_id = str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/probe"},
                   "response": {"status": 200, "bodyFileName": "save/body.xml"}}
        url = self.base_url + "/__admin/mappings"
        with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(mapping).encode(),
                                    method="POST", headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
            pass
        try:
            with urllib.request.urlopen(url + "/" + mapping_id, timeout=5) as response:
                before = json.load(response)
            self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put("save/body.xml", "<new/>"))
            self.assertEqual(201, self.create("post-mapping-check", "directory")[0])
            self.assertEqual(201, self.create("post-mapping-check/empty.xml", "file")[0])
            with urllib.request.urlopen(url + "/" + mapping_id, timeout=5) as response:
                self.assertEqual(before, json.load(response))
            with urllib.request.urlopen(self.base_url + "/__admin/requests", timeout=5) as response:
                self.assertEqual([], json.load(response)["requests"])
        finally:
            with urllib.request.urlopen(urllib.request.Request(url + "/" + mapping_id, method="DELETE"), timeout=5):
                pass


class ScenarioSaveDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True

    def put(self, path, content):
        return self.request("files/scenarios/content", method="PUT", body={"path": path, "content": content})

    def existing(self, path, content=b"old", mode=0o666):
        parent = (self.scenarios / path).parent
        parent.mkdir(parents=True, exist_ok=True)
        for candidate in [parent, *parent.parents]:
            if candidate == self.scenarios:
                break
            candidate.chmod(0o777)
        file = self.scenarios / path
        file.write_bytes(content)
        file.chmod(mode)
        return file

    def assert_save_error(self, path, content, status, code, unchanged=True):
        before = self.snapshot()
        actual, error = self.put(path, content)
        self.assertEqual(status, actual, error)
        self.assertEqual(code, error["error"]["code"])
        self.assertNotIn(str(self.scenarios), error["error"]["message"])
        if unchanged:
            self.assertEqual(before, self.snapshot())

    def test_formats_auxiliary_files_arbitrary_extensions_and_repeated_save_preserve_tree_and_responses(self):
        paths = ["put-root.config", "put-types/s/mappings/deep/calc.json", "put-types/s/body.xml",
                 "put-types/s/aux/note.txt", "put-types/s/aux/mappings", "put-types/s/space + файл.txt", "put-types/s/%2e%2e"]
        for path in paths:
            self.existing(path)
        tree = self.request("files/scenarios")
        responses = {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")}
        for path in paths:
            texts = ['{"response":{"status":200}}', '{}'] if path.endswith('/mappings/deep/calc.json') else [
                '{"response":{"status":200}}', "{invalid JSON", "<unclosed", "plain text", "second overwrite"]
            for text in texts:
                with self.subTest(path=path, text=text):
                    self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put(path, text))
                    self.assertEqual(text.encode("utf-8"), (self.scenarios / path).read_bytes())
                    self.assertEqual((200, {"content": text}), self.request("files/scenarios/content", path))
        self.assertEqual(tree, self.request("files/scenarios"))
        self.assertEqual(responses, {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")})

    def test_empty_unicode_bom_and_all_line_endings_are_exact(self):
        file = self.existing("put-text/body.txt")
        for text in ["", "Привет 世界 🚀", "\ufeff", "one\ntwo\n", "one\r\ntwo\r\n", "one\rtwo\r",
                     "\ufeffПривет 🚀\r\n\tsecond\nthird\rlast\r\n"]:
            with self.subTest(text=text):
                self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put("put-text/body.txt", text))
                self.assertEqual(text.encode("utf-8"), file.read_bytes())
                self.assertEqual((200, {"content": text}), self.request("files/scenarios/content", "put-text/body.txt"))

    def test_size_utf8_and_binary_validation_keep_original_bytes_identity_and_mtime(self):
        file = self.existing("put-validation/body.txt")
        self.assertEqual(200, self.put("put-validation/body.txt", "ж" * 128)[0])
        before = file.stat()
        for text, status, code in [("ж" * 129, 413, "FILE_TOO_LARGE"), ("x" * 257, 413, "FILE_TOO_LARGE"),
                                    ("\ufeff" + "x" * 254, 413, "FILE_TOO_LARGE"),
                                    ("a\x00b", 415, "UNSUPPORTED_TEXT"), ("\x7f", 415, "UNSUPPORTED_TEXT"),
                                    ("\u0085", 415, "UNSUPPORTED_TEXT"), ("\ud800", 415, "UNSUPPORTED_TEXT")]:
            self.assert_save_error("put-validation/body.txt", text, status, code)
            self.assertEqual(("ж" * 128).encode(), file.read_bytes())
            self.assertEqual((before.st_ino, before.st_mtime_ns), (file.stat().st_ino, file.stat().st_mtime_ns))

    def test_missing_files_directories_invalid_paths_and_other_objects_are_rejected_without_creation(self):
        self.existing("put-path/body.txt")
        for path in ["put-path/missing", "put-path/missing/deep/file.txt"]:
            self.assert_save_error(path, "new", 404, "NOT_FOUND")
            self.assertFalse((self.scenarios / path).exists())
        for path in ["", "../__files/payload.xml", "/etc/passwd", "C:/file", "a\\b", "a\x00b", "put-path/../body.txt"]:
            self.assert_save_error(path, "new", 400, "INVALID_PATH")
        for path in [".", "put-path"]:
            self.assert_save_error(path, "new", 400, "NOT_FILE")
        self.assert_save_error("put-path/body.txt/child", "new", 400, "NOT_DIRECTORY")
        pipe = self.scenarios / "put-path/pipe"
        os.mkfifo(pipe)
        try:
            self.assert_save_error("put-path/pipe", "new", 400, "NOT_FILE")
        finally:
            pipe.unlink()

    def test_final_parent_inside_dangling_and_loop_links_are_rejected(self):
        file = self.existing("put-links/body.txt", b"original")
        parent = file.parent
        for name, target, path in [("outside", self.responses, "outside/payload.xml"),
                                   ("inside", file, "inside"), ("dangling", parent / "missing", "dangling"),
                                   ("loop", parent, "loop/body.txt")]:
            link = parent / name
            link.symlink_to(target)
            try:
                self.assert_save_error("put-links/" + path, "new", 403, "FORBIDDEN_PATH")
            finally:
                link.unlink()
        self.assertEqual(b"original", file.read_bytes())

    def test_permissions_and_final_replace_failure_preserve_original_and_clean_temporary_files(self):
        private = self.existing("put-failure/private.txt", b"private", 0o444)
        locked = self.existing("put-failure/locked/body.txt", b"locked\r\n")
        sticky = self.existing("put-failure/sticky/body.txt", b"sticky\r\n")
        locked.parent.chmod(0o555)
        sticky.parent.chmod(0o1777)
        try:
            for file, status, code in [(private, 403, "ACCESS_DENIED"), (locked, 403, "ACCESS_DENIED"), (sticky, 500, "IO_ERROR")]:
                before = file.read_bytes()
                original = file.stat()
                self.assert_save_error(str(file.relative_to(self.scenarios)), "new", status, code, unchanged=False)
                self.assertEqual(before, file.read_bytes())
                self.assertEqual(original.st_ino, file.stat().st_ino)
                self.assertEqual(original.st_mtime_ns, file.stat().st_mtime_ns)
                self.assertEqual([], list(file.parent.glob(".zeta-*.tmp")))
        finally:
            locked.parent.chmod(0o777)
            sticky.parent.chmod(0o777)

    def test_atomic_replacement_preserves_posix_permissions_and_can_replace_binary_source(self):
        file = self.existing("put-atomic/body.any", b"\x00\xff", 0o666)
        original = file.stat()
        self.assertEqual(200, self.put("put-atomic/body.any", "valid\r\n")[0])
        self.assertEqual(b"valid\r\n", file.read_bytes())
        self.assertNotEqual(original.st_ino, file.stat().st_ino)
        self.assertEqual(stat.S_IMODE(original.st_mode), stat.S_IMODE(file.stat().st_mode))
        self.assertEqual(["body.any"], sorted(path.name for path in file.parent.iterdir()))

    def test_malformed_bodies_query_path_and_scope_are_rejected_before_writing(self):
        self.existing("put-request/body.txt")
        for body in [None, {}, [], {"path": "put-request/body.txt"}, {"path": 1, "content": "new"},
                     {"path": "put-request/body.txt", "content": None}, {"path": "put-request/body.txt", "content": {}},
                     {"path": "put-request/body.txt", "content": "new", "scope": "scenarios"}]:
            before = self.snapshot()
            status, error = self.request("files/scenarios/content", method="PUT", body=body)
            self.assertEqual(400, status, error)
            self.assertEqual("INVALID_REQUEST", error["error"]["code"])
            self.assertEqual(before, self.snapshot())
        for query in ["?path=put-request/body.txt", "?scope=scenarios", "?path=a&path=b"]:
            before = self.snapshot()
            status, error = self.request("files/scenarios/content", method="PUT", query=query,
                                         body={"path": "put-request/body.txt", "content": "new"})
            self.assertEqual(400, status, error)
            self.assertEqual("INVALID_REQUEST", error["error"]["code"])
            self.assertEqual(before, self.snapshot())

    def test_json_mapping_put_preserves_installed_mappings_active_native_state_journal_and_responses(self):
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/put-preserved"},
                   "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state = {"id": state_id, "scenarioName": "put-native", "requiredScenarioState": "Started", "newScenarioState": "ACTIVE",
                 "request": {"method": "GET", "url": "/put-native-state"}, "response": {"status": 200, "body": "active"}}
        path = "put-runtime/s/mappings/installed.json"
        self.existing(path, json.dumps(mapping).encode())
        url = self.base_url + "/__admin/mappings"
        def native(endpoint):
            with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        try:
            for item in [mapping, state]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(item).encode(), method="POST",
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.base_url + "/put-native-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertTrue(any(item["state"] == "ACTIVE" for item in before_native["scenarios"]["scenarios"]))
            self.assertEqual(1, len(before_native["requests"]["requests"]))
            before_responses = {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")}
            tree = self.request("files/scenarios")
            for text in ['{"response":{"status":503,"bodyFileName":"changed.xml"}}', '{}']:
                self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put(path, text))
                self.assertEqual((200, {"content": text}), self.request("files/scenarios/content", path))
                self.assertEqual(before_native, {name: native(name) for name in before_native})
                self.assertEqual(tree, self.request("files/scenarios"))
                self.assertEqual(before_responses, {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")})
        finally:
            for identity in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identity, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.base_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass


class ScenarioCreateDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True

    @classmethod
    def tearDownClass(cls):
        before = {key: value for key, value in cls.before.items() if key.startswith("__files/") or key == "__files"}
        after = {key: value for key, value in cls.snapshot().items() if key.startswith("__files/") or key == "__files"}
        if before != after:
            raise AssertionError("POST scenarios changed the responses area")

    def create_scenario_object(self, path, kind):
        return self.request("files/scenarios", method="POST", body={"path": path, "type": kind})

    def assert_scenario_error(self, path, kind, status, code):
        actual, body = self.create_scenario_object(path, kind)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_creates_root_group_root_scenario_and_deeply_grouped_scenario(self):
        for path, kind in [("post-group", "directory"), ("post-group/deep", "directory"),
                           ("post-root", "scenario"), ("post-group/deep/success", "scenario")]:
            self.assertEqual((201, {"path": path, "type": kind}), self.create_scenario_object(path, kind))
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertFalse(self.entry(tree["entries"], "post-group")["isScenario"])
        self.assertTrue(self.entry(tree["entries"], "post-root")["isScenario"])
        self.assertTrue(self.entry(tree["entries"], "post-group/deep/success")["isScenario"])
        for path in ["post-root/mappings", "post-group/deep/success/mappings"]:
            self.assertEqual([], list((self.scenarios / path).iterdir()))
            self.assertEqual({"name": "mappings", "type": "directory", "isScenario": False, "children": []}, self.entry(tree["entries"], path))

    def test_creates_empty_mapping_json_and_arbitrary_auxiliary_files_and_directories(self):
        self.assertEqual(201, self.create_scenario_object("post-files", "scenario")[0])
        for path in ["post-files/mappings/auth", "post-files/aux", "post-files/aux/deep"]:
            self.assertEqual(201, self.create_scenario_object(path, "directory")[0])
        paths = ["post-root-file.txt", "post-files/readme.txt", "post-files/mappings/calc.json",
                 "post-files/mappings/auth/calc.json", "post-files/aux/deep/settings.xml", "post-files/aux/mappings"]
        for path in paths:
            self.assertEqual((201, {"path": path, "type": "file"}), self.create_scenario_object(path, "file"))
            self.assertEqual(b"", (self.scenarios / path).read_bytes())
            self.assertEqual((200, {"content": ""}), self.request("files/scenarios/content", path))
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertTrue(self.entry(tree["entries"], "post-files")["isScenario"])
        self.assertFalse(self.entry(tree["entries"], "post-files/aux")["isScenario"])
        for path in paths:
            self.assertEqual({"name": Path(path).name, "type": "file"}, self.entry(tree["entries"], path))

    def test_manual_mappings_promotes_group_but_never_a_group_with_descendant_scenarios(self):
        for path in ["post-promote", "post-promote/a", "post-promote/a/deep", "post-promote/b", "post-promote/b/deep"]:
            self.assertEqual(201, self.create_scenario_object(path, "directory")[0])
        self.assertEqual(201, self.create_scenario_object("post-promote/a/deep/existing", "scenario")[0])
        before = self.snapshot()
        for path in ["post-promote/mappings", "post-promote/a/mappings", "mappings"]:
            self.assert_scenario_error(path, "directory", 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())
        self.assertEqual(201, self.create_scenario_object("post-promote/b/mappings", "directory")[0])
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertFalse(self.entry(tree["entries"], "post-promote")["isScenario"])
        self.assertTrue(self.entry(tree["entries"], "post-promote/b")["isScenario"])
        self.assertTrue(self.entry(tree["entries"], "post-promote/a/deep/existing")["isScenario"])

    def test_nested_scenario_and_mappings_requests_fail_before_any_filesystem_change(self):
        self.assertEqual(201, self.create_scenario_object("post-outer", "scenario")[0])
        for path in ["post-outer/aux", "post-outer/aux/deep", "post-outer/mappings/auth"]:
            self.assertEqual(201, self.create_scenario_object(path, "directory")[0])
        before = self.snapshot()
        for parent in ["post-outer", "post-outer/aux", "post-outer/aux/deep", "post-outer/mappings", "post-outer/mappings/auth"]:
            self.assert_scenario_error(parent + "/nested", "scenario", 400, "INVALID_PATH")
            if parent != "post-outer":
                self.assert_scenario_error(parent + "/mappings", "directory", 400, "INVALID_PATH")
        self.assert_scenario_error("post-outer/mappings", "directory", 409, "ALREADY_EXISTS")
        self.assert_scenario_error("mappings", "scenario", 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())

    def test_invalid_bodies_paths_missing_parents_and_conflicts_preserve_existing_objects(self):
        before = self.snapshot()
        file = self.scenarios / "team/quote/mappings/tariff.json"
        inode = file.stat().st_ino
        for kind in ["file", "directory", "scenario"]:
            for path in ["", ".", "..", "./", "../__files/new", "/tmp/new", "C:/new", "a\\b", "a\x00b", "a\nb", "a//b", "a/./b", "a/", "   "]:
                self.assert_scenario_error(path, kind, 400, "INVALID_PATH")
            self.assert_scenario_error("post-missing/child", kind, 404, "NOT_FOUND")
            self.assert_scenario_error("team/quote/mappings/tariff.json/child", kind, 400, "NOT_DIRECTORY")
            for path in ["team", "team/quote/mappings/tariff.json"]:
                self.assert_scenario_error(path, kind, 409, "ALREADY_EXISTS")
        for body in [None, {}, [], {"path": "post-invalid"}, {"path": 1, "type": "file"},
                     {"path": "post-invalid", "type": None}, {"path": "post-invalid", "type": "other"},
                     {"path": "post-invalid", "type": "scenario", "content": "x"}]:
            status, response = self.request("files/scenarios", method="POST", body=body)
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        for query in ["?path=post-invalid", "?scope=scenarios"]:
            status, response = self.request("files/scenarios", method="POST", query=query, body={"path": "post-invalid", "type": "scenario"})
            self.assertEqual(400, status, response)
            self.assertEqual("INVALID_REQUEST", response["error"]["code"])
        self.assertEqual(before, self.snapshot())
        self.assertEqual(inode, file.stat().st_ino)
        self.assertEqual(self.json_text.encode("utf-8"), file.read_bytes())

    def test_symbolic_links_in_parents_targets_markers_and_promoted_groups_are_rejected(self):
        link = self.scenarios / "link-cases/parent"
        link.symlink_to(self.responses)
        try:
            with self.links():
                before = self.snapshot()
                for kind in ["file", "directory", "scenario"]:
                    for path in ["link-cases/parent", "link-cases/parent/new", "link-cases/candidate/mappings", "link-cases/candidate/mappings/new"]:
                        self.assert_scenario_error(path, kind, 403, "FORBIDDEN_PATH")
                self.assert_scenario_error("link-cases/candidate/new", "scenario", 403, "FORBIDDEN_PATH")
                self.assertEqual(before, self.snapshot())
        finally:
            link.unlink()
        parent = self.scenarios / "post-link-group"
        (parent / "deep").mkdir(parents=True)
        parent.chmod(0o777)
        for destination in [self.responses, parent, parent / "missing"]:
            link = parent / "deep/link"
            link.symlink_to(destination)
            before = self.snapshot()
            self.assert_scenario_error("post-link-group/mappings", "directory", 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
            link.unlink()

    def test_access_errors_leave_no_partially_created_objects(self):
        for kind in ["file", "directory", "scenario"]:
            before = self.snapshot()
            self.assert_scenario_error("create-locked/new-" + kind, kind, 403, "ACCESS_DENIED")
            self.assertEqual(before, self.snapshot())
            self.assertFalse((self.scenarios / ("create-locked/new-" + kind)).exists())

    def test_scenario_post_and_patch_never_change_installed_mappings_active_states_or_journal(self):
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        existing = {"id": mapping_id, "request": {"method": "GET", "url": "/preserve-body-file-name"},
                    "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state_mapping = {"id": state_id, "scenarioName": "post-scenario-active-state", "requiredScenarioState": "Started",
                         "newScenarioState": "ACTIVE", "request": {"method": "GET", "url": "/activate-native-state"},
                         "response": {"status": 200, "body": "active"}}
        url = self.base_url + "/__admin/mappings"
        file = self.scenarios / "team/quote/mappings/preserve-reference.json"
        file.write_text(json.dumps(existing, indent=2) + "\n")
        def native(endpoint):
            with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        try:
            for mapping in [existing, state_mapping]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(mapping).encode(), method="POST",
                                            headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.base_url + "/activate-native-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            before = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertTrue(any(item["state"] == "ACTIVE" for item in before["scenarios"]["scenarios"]))
            self.assertEqual(1, len(before["requests"]["requests"]))
            original = file.read_bytes()
            for path, kind in [("post-unregistered", "scenario"), ("post-unregistered/mappings/calc.json", "file"),
                               ("post-unregistered/readme.txt", "file")]:
                self.assertEqual(201, self.create_scenario_object(path, kind)[0])
            for path, name in [("post-unregistered/mappings/calc.json", "renamed.json"),
                               ("post-unregistered", "patch-unregistered")]:
                self.assertEqual(200, self.request("files/scenarios", method="PATCH", body={"path": path, "newName": name})[0])
            # Renaming a parent group must also leave the native active state alone.
            for path, kind in [("patch-parent", "directory"), ("patch-parent/child", "scenario")]:
                self.assertEqual(201, self.create_scenario_object(path, kind)[0])
            self.assertEqual(200, self.request("files/scenarios", method="PATCH", body={"path": "patch-parent", "newName": "patch-parent-v2"})[0])
            self.assertEqual(before, {name: native(name) for name in before})
            self.assertEqual(original, file.read_bytes())
            self.assertEqual(b"", (self.scenarios / "patch-unregistered/mappings/renamed.json").read_bytes())
        finally:
            file.unlink()
            for identifier in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identifier, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.base_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass




class ScenarioDeleteDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True

    @classmethod
    def tearDownClass(cls):
        before = {key: value for key, value in cls.before.items() if key.startswith("__files/") or key == "__files"}
        after = {key: value for key, value in cls.snapshot().items() if key.startswith("__files/") or key == "__files"}
        if before != after:
            raise AssertionError("DELETE scenarios changed the responses area")

    def delete(self, path):
        return self.request("files/scenarios", path, method="DELETE")

    def assert_delete_error(self, path, status, code):
        actual, body = self.delete(path)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_deletes_files_and_a_file_named_mappings_with_empty_204_and_get_404(self):
        folder = self.folder("delete-files/s/mappings")
        (folder / "keep.json").write_bytes(b"neighbor")
        for path in ["delete-root.bin", "delete-files/s/readme", "delete-files/s/mappings/calc.json", "mappings"]:
            file = self.scenarios / path
            file.write_bytes(b"\x00\xff" * 200)
            self.assertEqual((204, {"body": ""}), self.delete(path))
            self.assertFalse(file.exists())
            self.assert_error("files/scenarios/content", path, 404, "NOT_FOUND")
            self.assert_delete_error(path, 404, "NOT_FOUND")
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertTrue(self.entry(tree["entries"], "delete-files/s")["isScenario"])
        self.assertEqual([{"name": "keep.json", "type": "file"}], self.entry(tree["entries"], "delete-files/s/mappings")["children"])
        self.assertNotIn("delete-root.bin", [entry["name"] for entry in tree["entries"]])
        self.assertEqual(b"neighbor", (folder / "keep.json").read_bytes())

    def test_deletes_empty_nonempty_auxiliary_and_nested_mapping_folders(self):
        self.folder("delete-user-empty")
        folder = self.folder("delete-user/s/mappings/auth/deep")
        (folder / "calc.json").write_bytes(b"unparsed")
        self.folder("delete-user/s/aux/deep")
        (self.scenarios / "delete-user/s/aux/deep/note").write_bytes(b"aux")
        (self.scenarios / "delete-user/s/mappings/keep.json").write_bytes(b"keep")
        for path in ["delete-user-empty", "delete-user/s/mappings/auth", "delete-user/s/aux"]:
            self.assertEqual((204, {"body": ""}), self.delete(path))
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertTrue(self.entry(tree["entries"], "delete-user/s")["isScenario"])
        self.assertEqual([{"name": "mappings", "type": "directory", "isScenario": False,
                          "children": [{"name": "keep.json", "type": "file"}]}], self.entry(tree["entries"], "delete-user/s")["children"])
        self.assert_error("files/scenarios/content", "delete-user/s/mappings/auth/deep/calc.json", 404, "NOT_FOUND")

    def test_deletes_whole_scenario_and_multi_scenario_group_preserving_all_neighbors(self):
        for path in ["delete-group/a/mappings/deep", "delete-group/b/mappings", "delete-group/deep/c/mappings",
                     "delete-group-backup/s/mappings"]:
            folder = self.folder(path)
            (folder / "calc.json").write_bytes(b"mapping bytes")
        (self.scenarios / "delete-group-backup/keep").write_bytes(b"neighbor")
        before = self.snapshot()
        self.assertEqual((204, {"body": ""}), self.delete("delete-group/a"))
        self.assertTrue((self.scenarios / "delete-group/b/mappings").is_dir())
        self.assertEqual((204, {"body": ""}), self.delete("delete-group"))
        after = self.snapshot()
        for key, value in before.items():
            if key == "scenarios/delete-group" or key.startswith("scenarios/delete-group/"):
                self.assertNotIn(key, after)
            elif key != "scenarios":
                self.assertEqual(value, after[key], key)
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertNotIn("delete-group", [entry["name"] for entry in tree["entries"]])
        self.assertTrue(self.entry(tree["entries"], "delete-group-backup/s")["isScenario"])

    def test_rejects_separate_service_mappings_deletion_without_changing_scenario_status(self):
        for path in ["delete-service/empty/mappings", "delete-service/full/mappings/deep"]:
            self.folder(path)
        (self.scenarios / "delete-service/full/mappings/deep/keep.json").write_bytes(b"keep")
        before = self.snapshot()
        for path in ["delete-service/empty/mappings", "delete-service/full/mappings"]:
            self.assert_delete_error(path, 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertTrue(self.entry(tree["entries"], "delete-service/empty")["isScenario"])
        self.assertTrue(self.entry(tree["entries"], "delete-service/full")["isScenario"])
        self.assertEqual((204, {"body": ""}), self.delete("delete-service/empty"))

    def test_invalid_paths_queries_bodies_and_missing_objects_preserve_the_workspace(self):
        folder = self.folder("delete-invalid")
        (folder / "keep").write_bytes(b"keep")
        before = self.snapshot()
        for path in ["", ".", "..", "./", "../__files", "/tmp/outside", "C:/file", "a\\b", "a\x00b", "a\nb", "a//b", "a/./b", "a/", " "]:
            self.assert_delete_error(path, 400, "INVALID_PATH")
        for path in ["delete-missing", "delete-missing/child"]:
            self.assert_delete_error(path, 404, "NOT_FOUND")
        self.assert_delete_error("delete-invalid/keep/child", 400, "NOT_DIRECTORY")
        for query in ["", "?path=delete-invalid&path=delete-invalid", "?scope=scenarios&path=delete-invalid"]:
            status, body = self.request("files/scenarios", method="DELETE", query=query)
            self.assertEqual(400, status, body)
            self.assertEqual("INVALID_REQUEST", body["error"]["code"])
        for payload in [{}, [], {"path": "delete-invalid"}]:
            status, body = self.request("files/scenarios", "delete-invalid", method="DELETE", body=payload)
            self.assertEqual(400, status, body)
            self.assertEqual("INVALID_REQUEST", body["error"]["code"])
        self.assertEqual(before, self.snapshot())
        self.assertTrue(self.scenarios.is_dir())

    def test_links_in_paths_or_deep_in_scenarios_are_rejected_before_any_deletion(self):
        folder = self.folder("delete-links/s/mappings/deep")
        (folder / "keep.json").write_bytes(b"keep mapping")
        (self.scenarios / "delete-links/s/readme").write_bytes(b"keep first")
        parent_link = self.scenarios / "delete-parent-link"
        file_link = self.scenarios / "delete-file-link"
        parent_link.symlink_to(self.responses)
        file_link.symlink_to(self.responses / "payload.xml")
        try:
            before = self.snapshot()
            for path in ["delete-parent-link", "delete-parent-link/payload.xml", "delete-file-link"]:
                self.assert_delete_error(path, 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
        finally:
            parent_link.unlink()
            file_link.unlink()
        link = folder / "link"
        for destination in [self.responses, self.scenarios / "delete-links", self.scenarios / "missing"]:
            link.symlink_to(destination)
            try:
                before = self.snapshot()
                for path in ["delete-links/s", "delete-links", "delete-links/s/mappings/deep", "delete-links/s/mappings/deep/link"]:
                    self.assert_delete_error(path, 403, "FORBIDDEN_PATH")
                self.assertEqual(before, self.snapshot())
            finally:
                link.unlink()

    def test_preflight_rejects_permission_and_unsupported_type_errors_without_partial_deletion(self):
        folder = self.folder("delete-denied/s/mappings/locked")
        (folder / "keep.json").write_bytes(b"keep locked")
        (self.scenarios / "delete-denied/s/readme").write_bytes(b"keep first")
        folder.chmod(0o555)
        try:
            before = self.snapshot()
            for path in ["delete-denied", "delete-denied/s", "delete-denied/s/mappings/locked/keep.json"]:
                self.assert_delete_error(path, 403, "ACCESS_DENIED")
            self.assertEqual(before, self.snapshot())
        finally:
            folder.chmod(0o777)
        folder.chmod(0o700)
        try:
            before = self.snapshot()
            self.assert_delete_error("delete-denied", 403, "ACCESS_DENIED")
            self.assertEqual(before, self.snapshot())
        finally:
            folder.chmod(0o777)
        fifo = folder / "pipe"
        os.mkfifo(fifo)
        try:
            before = self.snapshot()
            for path in ["delete-denied", "delete-denied/s/mappings/locked/pipe"]:
                self.assert_delete_error(path, 400, "NOT_FILE")
            self.assertEqual(before, self.snapshot())
        finally:
            fifo.unlink()

    def test_late_io_error_does_not_promise_rollback_and_never_changes_neighbors(self):
        folder = self.folder("delete-io/s/mappings/sticky")
        (folder / "blocked.json").write_bytes(b"root-owned sticky entry")
        (self.scenarios / "delete-io/first").write_bytes(b"may already be deleted")
        folder.chmod(0o1777)
        before = self.snapshot()
        self.assert_delete_error("delete-io", 500, "IO_ERROR")
        after = self.snapshot()
        self.assertTrue((self.scenarios / "delete-io").is_dir())
        self.assertEqual(b"root-owned sticky entry", (folder / "blocked.json").read_bytes())
        for key, value in before.items():
            if key != "scenarios/delete-io" and not key.startswith("scenarios/delete-io/"):
                self.assertEqual(value, after[key], key)
        # Traversal order and rollback after deletion starts are intentionally not promised.

    def test_delete_leaves_installed_mappings_native_active_state_and_nonempty_journal_unchanged(self):
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/delete-preserve-body"},
                   "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state = {"id": state_id, "scenarioName": "delete-native-state", "requiredScenarioState": "Started",
                 "newScenarioState": "ACTIVE", "request": {"method": "GET", "url": "/delete-set-state"},
                 "response": {"status": 200, "body": "active"}}
        folder = self.folder("delete-native-group/s/mappings")
        self.folder("delete-native-group/other/mappings")
        (folder / "installed.json").write_text(json.dumps(mapping) + "\n")
        (folder / "other.json").write_bytes(b"unregistered")
        url = self.base_url + "/__admin/mappings"
        def native(endpoint):
            with urllib.request.urlopen(self.base_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        try:
            for item in [mapping, state]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(item).encode(), method="POST",
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.base_url + "/delete-set-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            before = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertTrue(any(item["state"] == "ACTIVE" for item in before["scenarios"]["scenarios"]))
            self.assertEqual(1, len(before["requests"]["requests"]))
            for path in ["delete-native-group/s/mappings/installed.json", "delete-native-group/s", "delete-native-group"]:
                self.assertEqual((204, {"body": ""}), self.delete(path))
                self.assertEqual(before, {name: native(name) for name in before})
        finally:
            for identity in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identity, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.base_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass


class ScenarioRenameDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True

    @classmethod
    def tearDownClass(cls):
        before = {key: value for key, value in cls.before.items() if key.startswith("__files/") or key == "__files"}
        after = {key: value for key, value in cls.snapshot().items() if key.startswith("__files/") or key == "__files"}
        if before != after:
            raise AssertionError("PATCH scenarios changed the responses area")

    def rename(self, path, name):
        return self.request("files/scenarios", method="PATCH", body={"path": path, "newName": name})

    def assert_rename_error(self, path, name, status, code):
        actual, body = self.rename(path, name)
        self.assertEqual(status, actual, body)
        self.assertEqual(code, body["error"]["code"])
        self.assertNotIn("/opt/", body["error"]["message"])

    def test_renames_file_nested_folders_scenarios_and_multi_scenario_parent_group(self):
        base = self.folder("patch-group/a/mappings/auth")
        aux = self.folder("patch-group/a/aux/deep")
        self.folder("patch-group/b/mappings")
        source = base / "old.json"
        original = b'not parsed JSON\r\n\x00\xff'
        source.write_bytes(original)
        (base / "old.json.backup").write_bytes(b"sibling bytes")
        (aux / "readme").write_bytes(b"auxiliary")
        inode = source.stat().st_ino
        for path, name, result in [
            ("patch-group/a/mappings/auth/old.json", "new.json", "patch-group/a/mappings/auth/new.json"),
            ("patch-group/a/mappings/auth", "auth-v2", "patch-group/a/mappings/auth-v2"),
            ("patch-group/a/aux/deep", "renamed", "patch-group/a/aux/renamed"),
            ("patch-group/a", "success-v2", "patch-group/success-v2"),
            ("patch-group", "patch-group-v2", "patch-group-v2"),
        ]:
            self.assertEqual((200, {"path": result}), self.rename(path, name))
            self.assertFalse((self.scenarios / path).exists())
        result = self.scenarios / "patch-group-v2/success-v2/mappings/auth-v2/new.json"
        self.assertEqual(original, result.read_bytes())
        self.assertEqual(inode, result.stat().st_ino)
        self.assertEqual(b"sibling bytes", result.with_name("old.json.backup").read_bytes())
        self.assertEqual(b"auxiliary", (self.scenarios / "patch-group-v2/success-v2/aux/renamed/readme").read_bytes())
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertFalse(self.entry(tree["entries"], "patch-group-v2")["isScenario"])
        for path in ["patch-group-v2/success-v2", "patch-group-v2/b"]:
            self.assertTrue(self.entry(tree["entries"], path)["isScenario"])

    def test_directory_to_mappings_promotes_parent_and_preserves_content(self):
        folder = self.folder("patch-promote/plain/deep")
        (folder / "calc.json").write_bytes(b"{invalid JSON}\r\n")
        self.folder("patch-promote/aux")
        self.assertEqual((200, {"path": "patch-promote/mappings"}), self.rename("patch-promote/plain", "mappings"))
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertTrue(self.entry(tree["entries"], "patch-promote")["isScenario"])
        self.assertFalse(self.entry(tree["entries"], "patch-promote/mappings")["isScenario"])
        self.assertEqual((200, {"content": "{invalid JSON}\r\n"}), self.request("files/scenarios/content", "patch-promote/mappings/deep/calc.json"))

    def test_service_mappings_cannot_be_renamed(self):
        folder = self.folder("patch-service/s/mappings/deep")
        (folder / "keep.json").write_bytes(b"keep")
        before = self.snapshot()
        for name in ["new", "mappings", "aux"]:
            self.assert_rename_error("patch-service/s/mappings", name, 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())

    def test_rename_cannot_create_nested_scenarios_in_source_or_sibling_subtrees(self):
        for path in ["patch-nesting/group/candidate/deep/s/mappings", "patch-nesting/siblings/candidate",
                     "patch-nesting/siblings/other/s/mappings", "patch-nesting/outer/mappings/auth/plain",
                     "patch-nesting/outer/aux/deep/plain"]:
            self.folder(path)
        before = self.snapshot()
        for path in ["patch-nesting/group/candidate", "patch-nesting/group/candidate/deep/s",
                     "patch-nesting/siblings/candidate", "patch-nesting/outer/mappings/auth/plain",
                     "patch-nesting/outer/aux/deep/plain"]:
            self.assert_rename_error(path, "mappings", 400, "INVALID_PATH")
        self.assertEqual(before, self.snapshot())

    def test_file_named_mappings_does_not_promote_parent_and_can_be_renamed_again(self):
        folder = self.folder("patch-file-mappings")
        (folder / "source").write_bytes(b"keep")
        self.assertEqual((200, {"path": "patch-file-mappings/mappings"}), self.rename("patch-file-mappings/source", "mappings"))
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        self.assertFalse(self.entry(tree["entries"], "patch-file-mappings")["isScenario"])
        self.assertEqual((200, {"path": "patch-file-mappings/source"}), self.rename("patch-file-mappings/mappings", "source"))
        # A root file named mappings remains ordinary data as well.
        root_file = self.scenarios / "patch-root-file"
        root_file.write_bytes(b"root")
        try:
            self.assertEqual((200, {"path": "mappings"}), self.rename("patch-root-file", "mappings"))
            self.assertEqual(b"root", (self.scenarios / "mappings").read_bytes())
            self.assertEqual((200, {"path": "patch-root-file"}), self.rename("mappings", "patch-root-file"))
        finally:
            if (self.scenarios / "mappings").is_file():
                (self.scenarios / "mappings").unlink()

    def test_invalid_requests_conflicts_and_missing_paths_leave_tree_and_bytes_unchanged(self):
        folder = self.folder("patch-invalid")
        (folder / "source").write_bytes(b"source")
        (folder / "target").write_bytes(b"target")
        self.folder("patch-invalid/folder")
        inode = (folder / "source").stat().st_ino
        before = self.snapshot()
        for name in ["", " ", ".", "..", "dir/new", "/new", "a\\b", "C:new", "a\x00b", "a\nb"]:
            self.assert_rename_error("patch-invalid/source", name, 400, "INVALID_PATH")
        for path in ["", ".", "..", "../__files/payload.xml", "/tmp/source", "C:/source", "a\\b", "patch-invalid//source", "patch-invalid/./source", "patch-invalid/", " "]:
            self.assert_rename_error(path, "new", 400, "INVALID_PATH")
        for name in ["source", "target", "folder"]:
            self.assert_rename_error("patch-invalid/source", name, 409, "ALREADY_EXISTS")
        self.assert_rename_error("patch-missing/child", "new", 404, "NOT_FOUND")
        self.assert_rename_error("patch-invalid/source/child", "new", 400, "NOT_DIRECTORY")
        for body in [None, {}, [], {"path": "patch-invalid/source"}, {"path": 1, "newName": "new"},
                     {"path": "patch-invalid/source", "newName": None}, {"path": "patch-invalid/source", "newName": True},
                     {"path": "patch-invalid/source", "newName": "new", "type": "file"}]:
            status, result = self.request("files/scenarios", method="PATCH", body=body)
            self.assertEqual(400, status, result)
            self.assertEqual("INVALID_REQUEST", result["error"]["code"])
        for query in ["?path=patch-invalid/source", "?scope=scenarios"]:
            status, result = self.request("files/scenarios", method="PATCH", query=query, body={"path": "patch-invalid/source", "newName": "new"})
            self.assertEqual(400, status, result)
            self.assertEqual("INVALID_REQUEST", result["error"]["code"])
        self.assertEqual(before, self.snapshot())
        self.assertEqual(inode, (folder / "source").stat().st_ino)

    def test_links_in_sources_parents_targets_and_subtrees_cannot_be_renamed(self):
        folder = self.folder("patch-links")
        (folder / "source").write_bytes(b"source")
        candidate = self.folder("patch-links/group/candidate")
        other = self.folder("patch-links/group/other/deep")
        links = [folder / "link", folder / "dangling", other / "link"]
        links[0].symlink_to(self.responses)
        links[1].symlink_to(folder / "missing")
        links[2].symlink_to(self.responses)
        try:
            before = self.snapshot()
            for path in ["patch-links/link", "patch-links/dangling", "patch-links/link/payload.xml"]:
                self.assert_rename_error(path, "new", 403, "FORBIDDEN_PATH")
            for name in ["link", "dangling"]:
                self.assert_rename_error("patch-links/source", name, 403, "FORBIDDEN_PATH")
            self.assert_rename_error("patch-links/group/other", "new", 403, "FORBIDDEN_PATH")
            self.assert_rename_error("patch-links/group/candidate", "mappings", 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
        finally:
            for link in links:
                link.unlink()
        # Also refuse an ancestor's service marker when that marker is a link.
        marker = folder / "group/mappings"
        marker.symlink_to(self.responses)
        try:
            before = self.snapshot()
            self.assert_rename_error("patch-links/group/candidate", "mappings", 403, "FORBIDDEN_PATH")
            self.assertEqual(before, self.snapshot())
        finally:
            marker.unlink()

    def test_permission_errors_preserve_source_and_destination(self):
        folder = self.folder("patch-permissions")
        (folder / "source").write_bytes(b"keep")
        folder.chmod(0o555)
        try:
            before = self.snapshot()
            self.assert_rename_error("patch-permissions/source", "new", 403, "ACCESS_DENIED")
            self.assertEqual(before, self.snapshot())
        finally:
            folder.chmod(0o777)
        self.folder("patch-permissions/unreadable/deep").chmod(0o700)
        try:
            before = self.snapshot()
            self.assert_rename_error("patch-permissions/unreadable", "renamed", 403, "ACCESS_DENIED")
            self.assertEqual(before, self.snapshot())
        finally:
            (folder / "unreadable/deep").chmod(0o777)


class ScenarioRootMappingsDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True
    empty_scenarios_root = True

    def test_root_mappings_is_rejected_through_post_and_patch_in_an_empty_area(self):
        self.assertEqual([], list(self.scenarios.iterdir()))
        before = self.snapshot()
        for kind in ["directory", "scenario"]:
            status, body = self.request("files/scenarios", method="POST", body={"path": "mappings", "type": kind})
            self.assertEqual(400, status, body)
            self.assertEqual("INVALID_PATH", body["error"]["code"])
        self.assertEqual(before, self.snapshot())
        (self.scenarios / "plain").mkdir()
        before = self.snapshot()
        status, body = self.request("files/scenarios", method="PATCH", body={"path": "plain", "newName": "mappings"})
        self.assertEqual(400, status, body)
        self.assertEqual("INVALID_PATH", body["error"]["code"])
        self.assertEqual(before, self.snapshot())
        self.assertFalse((self.scenarios / "mappings").exists())


class ScenarioCreateRollbackDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True
    creation_umask = "0277"

    def test_failed_second_mkdir_removes_only_the_new_empty_scenario_directory(self):
        # Activate the pre-existing fixture scenario before the real second-mkdir failure.
        status, active = self.request("scenarios/activate", method="POST", body={"path": "team/quote"})
        self.assertEqual(200, status, active)
        before = self.snapshot()
        status, body = self.request("files/scenarios", method="POST", body={"path": "rollback-new", "type": "scenario"})
        self.assertEqual(403, status, body)
        self.assertEqual("ACCESS_DENIED", body["error"]["code"])
        self.assertFalse(body["created"]); self.assertTrue(body["creationStarted"])
        self.assertIsNone(body["state"]["activeScenario"])
        self.assertFalse(body["state"]["cleanupRequired"])
        self.assertEqual([], body["state"]["installedMappings"])
        self.assertFalse((self.scenarios / "rollback-new").exists())
        after = self.snapshot()
        self.assertEqual(before.keys(), after.keys())
        self.assertEqual({key: value for key, value in before.items() if key != "scenarios"},
                         {key: value for key, value in after.items() if key != "scenarios"})

    def test_preexisting_target_and_its_contents_are_not_cleanup_candidates(self):
        parent = self.scenarios / "rollback-existing"
        parent.mkdir()
        (parent / "keep.txt").write_bytes(b"must survive")
        inode = parent.stat().st_ino
        before = self.snapshot()
        status, body = self.request("files/scenarios", method="POST", body={"path": "rollback-existing", "type": "scenario"})
        self.assertEqual(409, status, body)
        self.assertEqual("ALREADY_EXISTS", body["error"]["code"])
        self.assertEqual(inode, parent.stat().st_ino)
        self.assertEqual(before, self.snapshot())


class ScenarioLifecycleDockerTest(WireMockFixture):
    writable = True
    scenarios_writable = True
    native_response_files = True
    max_file_bytes = 4096

    def setUp(self):
        self.prefix = "lifecycle-" + uuid.uuid4().hex[:8]
        self.assertEqual(200, self.request("scenarios/stop", method="POST")[0])

    def tearDown(self):
        self.assertEqual(200, self.request("scenarios/stop", method="POST")[0])

    def native(self, endpoint, method="GET", body=None):
        data = None if body is None else json.dumps(body).encode("utf-8")
        req = urllib.request.Request(self.base_url + "/__admin/" + endpoint, data=data, method=method,
                                     headers={"Content-Type": "application/json", "X-Zeta-Request": "1"})
        try:
            response = urllib.request.urlopen(req, timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            data = response.read()
            return response.status, json.loads(data) if data else None

    def scenario(self, suffix, mappings):
        name = self.prefix + "/" + suffix
        directory = self.folder(name + "/mappings")
        for filename, mapping in mappings.items():
            path = directory / filename
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(mapping) if isinstance(mapping, dict) else mapping, encoding="utf-8")
            path.chmod(0o666)
        for child in directory.rglob("*"):
            if child.is_dir():
                child.chmod(0o777)
        return name

    def mapping(self, suffix, body, **extra):
        return {"request": {"method": "GET", "url": "/" + self.prefix + "/" + suffix},
                "response": {"status": 200, "body": body}, **extra}

    def activate(self, path):
        return self.request("scenarios/activate", method="POST", body={"path": path})

    def serve(self, suffix):
        try:
            response = urllib.request.urlopen(self.base_url + "/" + self.prefix + "/" + suffix, timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            return response.status, response.read().decode("utf-8")

    def put_mapping(self, path, content):
        if isinstance(content, dict):
            content = json.dumps(content)
        return self.request("files/scenarios/content", method="PUT", body={"path": path, "content": content})

    def delete_scenario(self, path):
        return self.request("files/scenarios", path, method="DELETE")

    def patch_scenario(self, path, name):
        return self.request("files/scenarios", method="PATCH", body={"path": path, "newName": name})

    def test_empty_nonempty_switch_reactivate_and_repeat_stop_serve_actual_requests(self):
        empty = self.scenario("empty", {})
        self.assertEqual(empty, self.activate(empty)[1]["activeScenario"])
        self.assertEqual([], self.request("scenarios")[1]["installedMappings"])
        a = self.scenario("a", {"one.json": self.mapping("service", "first")})
        b = self.scenario("b", {"nested/two.json": self.mapping("service", "second")})
        status, state = self.activate(a)
        self.assertEqual(200, status, state)
        self.assertEqual((200, "first"), self.serve("service"))
        self.assertEqual(a + "/mappings/one.json", state["installedMappings"][0]["sourcePath"])
        self.assertEqual(b, self.activate(b)[1]["activeScenario"])
        self.assertEqual((200, "second"), self.serve("service"))
        (self.scenarios / b / "mappings/nested/two.json").write_text(json.dumps(self.mapping("service", "updated")))
        self.assertEqual(200, self.activate(b)[0])
        self.assertEqual((200, "updated"), self.serve("service"))
        listed = self.request("scenarios")[1]
        self.assertIn(a, listed["scenarios"])
        self.assertEqual(b, listed["activeScenario"])
        self.assertFalse(listed["cleanupRequired"])
        for _ in range(2):
            status, state = self.request("scenarios/stop", method="POST")
            self.assertEqual(200, status, state)
            self.assertIsNone(state["activeScenario"])
            self.assertEqual([], state["installedMappings"])
        self.assertEqual(404, self.serve("service")[0])

    def test_body_file_name_uses_shared_response_file_without_copy_or_rewrite(self):
        mapping = self.mapping("file", "ignored")
        mapping["response"] = {"status": 200, "bodyFileName": "payload.xml"}
        ours = self.scenario("file", {"a.json": mapping})
        before = self.snapshot()
        self.assertEqual(200, self.activate(ours)[0])
        self.assertEqual((200, self.xml_text), self.serve("file"))
        runtime = self.native("mappings")[1]["mappings"]
        rule = runtime[0]
        self.assertEqual("payload.xml", rule["response"]["bodyFileName"])
        self.assertFalse(rule["persistent"])
        self.assertEqual(before, self.snapshot())

    def test_mapping_put_patch_and_scenario_delete_are_coordinated_with_runtime(self):
        mapping = self.mapping("files", "old")
        ours = self.scenario("files", {"a.json": mapping})
        self.assertEqual(200, self.activate(ours)[0])
        runtime = self.native("mappings")[1]
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": ours + "/mappings/notes.txt", "type": "file"})[0])
        mapping["response"]["body"] = "new"
        status, saved = self.request("files/scenarios/content", method="PUT", body={"path": ours + "/mappings/a.json", "content": json.dumps(mapping)})
        self.assertEqual(200, status, saved)
        self.assertTrue(saved["mappingUpdated"])
        self.assertEqual(runtime["mappings"][0]["id"], self.request("scenarios")[1]["installedMappings"][0]["id"])
        runtime = self.native("mappings")[1]
        self.assertEqual(200, self.request("files/scenarios", method="PATCH", body={"path": ours + "/mappings/a.json", "newName": "renamed.json"})[0])
        self.assertEqual(runtime, self.native("mappings")[1])
        self.assertEqual((200, "new"), self.serve("files"))
        self.assertEqual(200, self.activate(ours)[0])
        self.assertEqual((200, "new"), self.serve("files"))
        self.assertEqual(204, self.request("files/scenarios", ours, method="DELETE")[0])
        status, state = self.request("scenarios")
        self.assertEqual(200, status, state)
        self.assertIsNone(state["activeScenario"])
        self.assertEqual([], state["installedMappings"])
        self.assertNotIn(ours, state["scenarios"])
        self.assertEqual(404, self.activate(ours)[0])
        self.assertEqual(404, self.serve("files")[0])

    def test_invalid_lifecycle_requests_leave_current_state_unchanged(self):
        ours = self.scenario("valid", {"a.json": self.mapping("valid", "valid")})
        self.assertEqual(200, self.activate(ours)[0])
        for body in [None, {}, [], {"path": None}, {"path": 1}, {"path": ours, "extra": True}]:
            status, error = self.request("scenarios/activate", method="POST", body=body)
            self.assertEqual(400, status, error)
            self.assertEqual("INVALID_REQUEST", error["error"]["code"])
        for path in ["", "../bad", "/tmp", "C:/temp", "bad\\name"]:
            self.assertEqual(400, self.activate(path)[0])
        self.assertEqual(404, self.activate("nonexistent-" + self.prefix)[0])
        self.assertEqual(400, self.request("scenarios/stop", method="POST", body={})[0])
        self.assertEqual(400, self.request("scenarios/activate", query="?path=bad", method="POST", body={"path": ours})[0])
        self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])

    def test_mapping_put_edits_actual_response_preserving_uuid_neighbors_and_user_metadata(self):
        ours = self.scenario("edit", {"a.json": self.mapping("edit", "old"), "neighbor.json": self.mapping("neighbor", "neighbor")})
        state = self.activate(ours)[1]
        by_path = {item["sourcePath"]: item["id"] for item in state["installedMappings"]}
        identifier = by_path[ours + "/mappings/a.json"]
        neighbor = by_path[ours + "/mappings/neighbor.json"]
        before_neighbor = self.native("mappings/" + neighbor)[1]
        mapping = self.mapping("edit", "updated", metadata={"user": {"x": [1, True]}})
        content = "\ufeff" + json.dumps(mapping, indent=0).replace("\n", "\r\n") + "\r\n"
        for _ in range(2):
            self.assertEqual((200, {"saved": True, "mappingUpdated": True}), self.put_mapping(ours + "/mappings/a.json", content))
            self.assertEqual((200, "updated"), self.serve("edit"))
        actual = self.native("mappings/" + identifier)[1]
        self.assertEqual({"user": {"x": [1, True]}}, actual["metadata"])
        self.assertFalse(actual["persistent"])
        self.assertEqual(before_neighbor, self.native("mappings/" + neighbor)[1])
        self.assertEqual(content.encode("utf-8"), (self.scenarios / ours / "mappings/a.json").read_bytes())
        self.assertEqual(2, len(self.request("scenarios")[1]["installedMappings"]))

    def test_invalid_mapping_put_preserves_files_inode_runtime_and_journal_for_active_and_inactive(self):
        active = self.scenario("active", {"a.json": self.mapping("active", "active")})
        inactive = self.scenario("inactive", {"a.json": self.mapping("inactive", "inactive")})
        self.assertEqual(200, self.activate(active)[0])
        before = self.snapshot()
        runtime = {name: self.native(name)[1] for name in ["mappings", "scenarios", "requests"]}
        for scenario in [active, inactive]:
            for text in ["{broken", "null", "[]", "", '{"request":42}', '{} {}']:
                status, error = self.put_mapping(scenario + "/mappings/a.json", text)
                self.assertEqual(422, status, error)
                self.assertFalse(error["saved"])
                self.assertEqual("INVALID_MAPPING", error["error"]["code"])
                self.assertIn(scenario + "/mappings/a.json", error["error"]["message"])
        self.assertEqual(before, self.snapshot())
        self.assertEqual(runtime, {name: self.native(name)[1] for name in runtime})

    def test_inactive_mapping_and_auxiliary_json_put_do_not_change_native_runtime(self):
        active = self.scenario("active", {"a.json": self.mapping("active", "active")})
        inactive = self.scenario("inactive", {"a.json": "{}"})
        self.activate(active)
        before = self.native("mappings")[1]
        path = inactive + "/mappings/a.json"
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put_mapping(path, self.mapping("inactive", "saved")))
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": active + "/aux.json", "type": "file"})[0])
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.put_mapping(active + "/aux.json", "{invalid JSON"))
        self.assertEqual(before, self.native("mappings")[1])
        self.assertEqual(404, self.serve("inactive")[0])

    def test_new_posted_mapping_is_added_only_on_valid_put_without_duplicate_or_neighbor_reinstall(self):
        ours = self.scenario("new", {"old.json": self.mapping("old", "old")})
        self.activate(ours)
        existing = self.native("mappings")[1]["mappings"][0]
        path = ours + "/mappings/new.json"
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": path, "type": "file"})[0])
        self.assertEqual(existing, self.native("mappings/" + existing["id"])[1])
        self.assertEqual(422, self.put_mapping(path, "{broken")[0])
        mapping = self.mapping("new", "new")
        self.assertEqual((200, {"saved": True, "mappingUpdated": True}), self.put_mapping(path, mapping))
        first = next(item["id"] for item in self.request("scenarios")[1]["installedMappings"] if item["sourcePath"] == path)
        self.assertEqual((200, "new"), self.serve("new"))
        self.assertEqual(200, self.put_mapping(path, mapping)[0])
        self.assertEqual(first, next(item["id"] for item in self.request("scenarios")[1]["installedMappings"] if item["sourcePath"] == path))
        self.assertEqual(existing, self.native("mappings/" + existing["id"])[1])
        self.assertEqual(2, len(self.request("scenarios")[1]["installedMappings"]))

    def test_mapping_put_uuid_policy_preserves_id_and_rejects_other_source_collisions(self):
        ours = self.scenario("ids", {"a.json": self.mapping("ids", "old"), "b.json": self.mapping("b", "b")})
        state = self.activate(ours)[1]
        path = ours + "/mappings/a.json"
        identifier = next(item["id"] for item in state["installedMappings"] if item["sourcePath"] == path)
        file = self.scenarios / path
        before = self.snapshot()
        status, error = self.put_mapping(path, self.mapping("ids", "bad", id=str(uuid.uuid4())))
        self.assertEqual(409, status, error)
        self.assertEqual("MAPPING_ID_CHANGE", error["error"]["code"])
        self.assertFalse(error["saved"])
        self.assertEqual(before, self.snapshot())
        for extra in [{"id": identifier}, {"uuid": identifier}, {}, {"id": None}]:
            self.assertEqual(200, self.put_mapping(path, self.mapping("ids", "updated", **extra))[0])
            self.assertEqual("updated", self.native("mappings/" + identifier)[1]["response"]["body"])
        new_path = ours + "/mappings/new.json"
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": new_path, "type": "file"})[0])
        for claimed in [identifier]:
            self.assertEqual(409, self.put_mapping(new_path, self.mapping("stolen", "bad", id=claimed))[0])
            self.assertEqual(b"", (self.scenarios / new_path).read_bytes())

    def test_mapping_write_failure_preserves_runtime_and_original_bytes(self):
        ours = self.scenario("denied", {"a.json": self.mapping("denied", "old")})
        self.assertEqual(200, self.activate(ours)[0])
        file = self.scenarios / ours / "mappings/a.json"
        file.chmod(0o444)
        before = self.snapshot()
        runtime = self.native("mappings")[1]
        status, error = self.put_mapping(ours + "/mappings/a.json", self.mapping("denied", "new"))
        self.assertEqual(403, status, error)
        self.assertEqual("ACCESS_DENIED", error["error"]["code"])
        self.assertEqual(before, self.snapshot())
        self.assertEqual(runtime, self.native("mappings")[1])

    def test_delete_empty_json_auxiliary_inactive_and_prefix_neighbor_groups_leave_runtime_unchanged(self):
        ours = self.scenario("active", {"a.json": self.mapping("active", "active")})
        inactive = self.scenario("inactive", {"a.json": self.mapping("inactive", "inactive")})
        unrelated = self.scenario("active-other/s", {"a.json": self.mapping("other", "other")})
        self.activate(ours)
        empty = ours + "/mappings/empty.json"
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": empty, "type": "file"})[0])
        self.folder(ours + "/aux")
        (self.scenarios / ours / "aux/notes.json").write_bytes(b"auxiliary")
        runtime = self.native("mappings")[1]
        for path in [empty, ours + "/aux", inactive + "/mappings/a.json", inactive, unrelated.rsplit("/", 1)[0]]:
            self.assertEqual((204, {"body": ""}), self.delete_scenario(path))
            self.assertEqual(runtime, self.native("mappings")[1])
            self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])

    def test_delete_preflight_failure_preserves_active_scenario_files_runtime_and_journal(self):
        ours = self.scenario("preflight", {"a.json": self.mapping("active", "active")})
        self.activate(ours)
        link = self.scenarios / ours / "link"
        link.symlink_to(self.responses)
        before = self.snapshot(); runtime = {name: self.native(name)[1] for name in ["mappings", "scenarios", "requests"]}
        try:
            for path, status, code in [(ours, 403, "FORBIDDEN_PATH"), (self.prefix, 403, "FORBIDDEN_PATH"),
                                       (ours + "/mappings", 400, "INVALID_PATH"), (ours + "/missing", 404, "NOT_FOUND")]:
                actual, error = self.delete_scenario(path)
                self.assertEqual(status, actual, error); self.assertEqual(code, error["error"]["code"])
                self.assertEqual(before, self.snapshot())
                self.assertEqual(runtime, {name: self.native(name)[1] for name in runtime})
        finally:
            link.unlink()
        self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])

    def test_delete_filesystem_error_after_stopping_active_ancestor_does_not_restore_activity(self):
        ours = self.scenario("late-stop/s", {"a.json": self.mapping("active", "active")})
        self.activate(ours)
        locked = self.folder(ours + "/sticky")
        blocked = locked / "blocked.txt"
        blocked.write_bytes(b"keep after failure")
        locked.chmod(0o1777)
        status, error = self.delete_scenario(ours.rsplit("/", 1)[0])
        self.assertEqual(500, status, error)
        self.assertTrue(error["deletionStarted"]); self.assertFalse(error["deleted"])
        self.assertIsNone(error["state"]["activeScenario"])
        self.assertFalse(error["state"]["cleanupRequired"])
        self.assertEqual(b"keep after failure", blocked.read_bytes())
        self.assertEqual(404, self.serve("active")[0])

    def test_post_empty_json_then_patch_does_not_register_until_first_valid_put(self):
        ours = self.scenario("post-empty", {})
        self.assertEqual(200, self.activate(ours)[0])
        path = ours + "/mappings/new.json"
        before = self.native("mappings")[1]
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": path, "type": "file"})[0])
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": ours + "/aux", "type": "directory"})[0])
        self.assertEqual(before, self.native("mappings")[1])
        self.assertEqual((200, {"path": ours + "/mappings/renamed.json"}), self.patch_scenario(path, "renamed.json"))
        self.assertEqual(before, self.native("mappings")[1])
        self.assertEqual((200, {"saved": True, "mappingUpdated": True}), self.put_mapping(ours + "/mappings/renamed.json", self.mapping("posted", "posted")))
        self.assertEqual((200, "posted"), self.serve("posted"))
        self.assertEqual(ours + "/mappings/renamed.json", self.request("scenarios")[1]["installedMappings"][0]["sourcePath"])

    def test_active_json_patch_preserves_uuid_http_and_neighbor_then_put_uses_new_path(self):
        mapping = self.mapping("rename", "old", metadata={"custom": {"x": 1}})
        ours = self.scenario("rename", {"a.json": mapping, "other.json": self.mapping("other", "other")})
        state = self.activate(ours)[1]
        identifier = next(item["id"] for item in state["installedMappings"] if item["sourcePath"].endswith("/a.json"))
        other = next(item["id"] for item in state["installedMappings"] if item["sourcePath"].endswith("/other.json"))
        before = self.native("mappings/" + identifier)[1]
        neighbor = self.native("mappings/" + other)[1]
        content = (self.scenarios / ours / "mappings/a.json").read_bytes()
        self.assertEqual((200, {"path": ours + "/mappings/b.json"}), self.patch_scenario(ours + "/mappings/a.json", "b.json"))
        self.assertEqual(before, self.native("mappings/" + identifier)[1])
        self.assertEqual(neighbor, self.native("mappings/" + other)[1])
        self.assertEqual(content, (self.scenarios / ours / "mappings/b.json").read_bytes())
        self.assertEqual((200, "old"), self.serve("rename"))
        mapping["response"]["body"] = "new"
        self.assertEqual(200, self.put_mapping(ours + "/mappings/b.json", mapping)[0])
        self.assertEqual("new", self.native("mappings/" + identifier)[1]["response"]["body"])
        self.assertEqual(2, len(self.request("scenarios")[1]["installedMappings"]))

    def test_active_folder_patch_remaps_deep_sources_without_touching_prefix_neighbor(self):
        ours = self.scenario("folders", {"group/a.json": self.mapping("a", "a"), "group/deep/b.json": self.mapping("b", "b"),
                                         "group-other/c.json": self.mapping("c", "c")})
        state = self.activate(ours)[1]
        ids = {item["sourcePath"]: item["id"] for item in state["installedMappings"]}
        other = ids[ours + "/mappings/group-other/c.json"]
        neighbor = self.native("mappings/" + other)[1]
        runtime = self.native("mappings")[1]
        self.assertEqual(200, self.patch_scenario(ours + "/mappings/group", "moved")[0])
        self.assertEqual(runtime, self.native("mappings")[1])
        moved = {item["sourcePath"]: item["id"] for item in self.request("scenarios")[1]["installedMappings"]}
        self.assertEqual({old.replace("mappings/group/", "mappings/moved/"): identifier for old, identifier in ids.items()}, moved)
        self.assertEqual(neighbor, self.native("mappings/" + other)[1])
        self.assertEqual((200, "b"), self.serve("b"))

    def test_extension_demote_removes_and_valid_promotion_adds_rule_without_reinstalling_neighbors(self):
        ours = self.scenario("extensions", {"a.json": self.mapping("extension", "same"), "other.json": self.mapping("other", "other")})
        state = self.activate(ours)[1]
        identifier = next(item["id"] for item in state["installedMappings"] if item["sourcePath"].endswith("/a.json"))
        other = next(item["id"] for item in state["installedMappings"] if item["sourcePath"].endswith("/other.json"))
        neighbor = self.native("mappings/" + other)[1]
        self.assertEqual(200, self.patch_scenario(ours + "/mappings/a.json", "a.txt")[0])
        self.assertEqual(404, self.native("mappings/" + identifier)[0])
        self.assertEqual(404, self.serve("extension")[0])
        self.assertEqual(200, self.patch_scenario(ours + "/mappings/a.txt", "a.json")[0])
        self.assertEqual((200, "same"), self.serve("extension"))
        self.assertEqual(neighbor, self.native("mappings/" + other)[1])
        self.assertEqual(2, len(self.request("scenarios")[1]["installedMappings"]))

    def test_bad_extension_promotion_and_filesystem_conflict_preserve_files_and_runtime(self):
        ours = self.scenario("invalid-ext", {"a.json": self.mapping("valid", "valid"), "bad.txt": "{broken", "taken.json": self.mapping("taken", "taken")})
        self.activate(ours)
        before = self.snapshot(); runtime = self.native("mappings")[1]
        status, error = self.patch_scenario(ours + "/mappings/bad.txt", "bad.json")
        self.assertEqual(422, status, error)
        self.assertEqual("INVALID_MAPPING", error["error"]["code"])
        self.assertEqual(409, self.patch_scenario(ours + "/mappings/a.json", "taken.json")[0])
        self.assertEqual(before, self.snapshot()); self.assertEqual(runtime, self.native("mappings")[1])

    def test_inactive_and_auxiliary_renames_do_not_modify_runtime_or_activate_other_scenarios(self):
        active = self.scenario("active", {"a.json": self.mapping("active", "active")})
        inactive = self.scenario("inactive", {"valid.txt": self.mapping("inactive", "inactive")})
        self.activate(active)
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": active + "/aux.json", "type": "file"})[0])
        before = self.native("mappings")[1]
        self.assertEqual(200, self.patch_scenario(active + "/aux.json", "notes.json")[0])
        self.assertEqual(200, self.patch_scenario(inactive + "/mappings/valid.txt", "valid.json")[0])
        self.folder(active + "/aux-directory")
        self.assertEqual(200, self.patch_scenario(active + "/aux-directory", "notes-directory")[0])
        self.assertEqual(200, self.patch_scenario(inactive, "renamed-inactive")[0])
        neighbor = self.scenario("active-other/s", {"a.json": self.mapping("neighbor", "neighbor")})
        self.assertEqual(200, self.patch_scenario(neighbor.rsplit("/", 1)[0], "neighbor-group")[0])
        new_scenario = self.prefix + "/new-scenario"
        self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": new_scenario, "type": "scenario"})[0])
        self.assertEqual(before, self.native("mappings")[1])
        self.assertEqual(active, self.request("scenarios")[1]["activeScenario"])

    def test_structural_patch_preflight_failure_preserves_activity_files_and_runtime(self):
        ours = self.scenario("structural-preflight", {"a.json": self.mapping("active", "active")})
        self.folder(self.prefix + "/taken"); self.activate(ours)
        before = self.snapshot(); runtime = self.native("mappings")[1]
        for name, status, code in [("taken", 409, "ALREADY_EXISTS"), ("mappings", 400, "INVALID_PATH"), ("../bad", 400, "INVALID_PATH")]:
            actual, error = self.patch_scenario(ours, name)
            self.assertEqual(status, actual, error); self.assertEqual(code, error["error"]["code"])
            self.assertEqual(before, self.snapshot()); self.assertEqual(runtime, self.native("mappings")[1])
            self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])
        link = self.scenarios / ours / "link"
        link.symlink_to(self.responses)
        try:
            before = self.snapshot()
            status, error = self.patch_scenario(self.prefix, self.prefix + "-moved")
            self.assertEqual(403, status, error); self.assertEqual("FORBIDDEN_PATH", error["error"]["code"])
            self.assertEqual(before, self.snapshot()); self.assertEqual(runtime, self.native("mappings")[1])
        finally:
            link.unlink()
        self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])

    def test_structural_patch_denied_parent_is_preflight_and_keeps_active_runtime(self):
        ours = self.scenario("permission/s", {"a.json": self.mapping("active", "active")})
        self.assertEqual(200, self.activate(ours)[0])
        parent = (self.scenarios / ours).parent
        runtime = self.native("mappings")[1]
        parent.chmod(0o555)
        try:
            before = self.snapshot()
            status, error = self.patch_scenario(ours, "renamed")
            self.assertEqual(403, status, error)
            self.assertEqual("ACCESS_DENIED", error["error"]["code"])
            self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])
            self.assertEqual(runtime, self.native("mappings")[1])
            self.assertEqual(before, self.snapshot())
        finally:
            parent.chmod(0o777)

    def test_structural_patch_move_failure_after_successful_stop_keeps_original_path_and_stopped_state(self):
        ours = self.scenario("structural-sticky/s", {"a.json": self.mapping("active", "active")})
        state = self.activate(ours)[1]; identifier = state["installedMappings"][0]["id"]
        parent = (self.scenarios / ours).parent
        # Root-owned source in a sticky parent: preflight succeeds, Files.move fails for UID 65534.
        parent.chmod(0o1777)
        before = self.snapshot(); journal = self.native("requests")[1]
        status, error = self.patch_scenario(ours, "renamed")
        self.assertEqual(500, status, error); self.assertEqual("IO_ERROR", error["error"]["code"])
        self.assertFalse(error["renamed"]); self.assertEqual(ours, error["path"])
        self.assertIsNone(error["state"]["activeScenario"]); self.assertFalse(error["state"]["cleanupRequired"])
        self.assertEqual([], error["state"]["installedMappings"]); self.assertEqual(before, self.snapshot())
        self.assertEqual(404, self.native("mappings/" + identifier)[0]); self.assertEqual(journal, self.native("requests")[1])

    def test_restart_does_not_restore_active_scenario_or_runtime_rules(self):
        ours = self.scenario("restart", {"a.json": self.mapping("restart", "active")})
        self.assertEqual(200, self.activate(ours)[0])
        before = self.snapshot()
        subprocess.run(["docker", "restart", self.container], check=True, stdout=subprocess.DEVNULL)
        published = subprocess.check_output(["docker", "port", self.container, "8080/tcp"], text=True).strip()
        type(self).base_url = "http://" + published
        deadline = time.monotonic() + 25
        while True:
            try:
                status, state = self.request("scenarios")
                if status == 200:
                    break
            except OSError:
                pass
            if time.monotonic() >= deadline:
                logs = subprocess.check_output(["docker", "logs", self.container], text=True, stderr=subprocess.STDOUT)
                self.fail("WireMock failed to restart: " + logs[-3000:])
            time.sleep(.2)
        self.assertIsNone(state["activeScenario"])
        self.assertTrue(state["cleanupRequired"])
        self.assertEqual([], state["installedMappings"])
        self.assertEqual([], self.native("mappings")[1]["mappings"])
        self.assertEqual(before, self.snapshot())

    def test_invalid_activation_clears_previous_runtime_and_duplicate_ids_are_rejected(self):
        good = self.scenario("good", {"a.json": self.mapping("good", "working")})
        identifier = str(uuid.uuid4())
        for files in [{"a-valid.json": self.mapping("unused", "unused"), "z-bad.json": "{broken"},
                      {"a.json": self.mapping("a", "a", id=identifier), "b.json": self.mapping("b", "b", id=identifier)}]:
            self.assertEqual(200, self.activate(good)[0])
            self.assertEqual((200, "working"), self.serve("good"))
            bad = self.scenario("bad-" + uuid.uuid4().hex[:5], files)
            status, error = self.activate(bad)
            self.assertEqual(422, status, error)
            self.assertEqual("INVALID_MAPPING", error["error"]["code"])
            self.assertEqual([], self.native("mappings")[1]["mappings"])
            self.assertEqual([], self.native("requests")[1]["requests"])
            state = self.request("scenarios")[1]
            self.assertIsNone(state["activeScenario"])
            self.assertEqual([], state["installedMappings"])
            self.assertFalse(state["cleanupRequired"])
        self.assertEqual(200, self.activate(good)[0])
        self.assertEqual((200, "working"), self.serve("good"))

    def test_switch_clears_history_while_stop_preserves_it_and_workspace(self):
        a = self.scenario("history-a", {"a.json": self.mapping("a", "a")})
        b = self.scenario("history-b", {"b.json": self.mapping("b", "b")})
        before = self.snapshot()
        self.activate(a); self.assertEqual((200, "a"), self.serve("a"))
        self.assertTrue(self.native("requests")[1]["requests"])
        self.activate(b)
        self.assertEqual([], self.native("requests")[1]["requests"])
        self.assertEqual((200, "b"), self.serve("b"))
        history = self.native("requests")[1]
        self.request("scenarios/stop", method="POST")
        self.assertEqual(history, self.native("requests")[1])
        self.assertEqual([], self.native("mappings")[1]["mappings"])
        self.assertEqual(before, self.snapshot())
        urls = {item["request"]["url"] for item in history["requests"]}
        self.assertNotIn("/" + self.prefix + "/a", urls); self.assertIn("/" + self.prefix + "/b", urls)

    def test_native_state_and_user_metadata_survive_addressed_changes_and_restart_on_activation(self):
        name = self.prefix + "-flow"
        mapping = self.mapping("state", "ok", scenarioName=name, requiredScenarioState="Started", newScenarioState="Done",
                               metadata={"zeta": {"custom": True}, "user": [1, 2]})
        ours = self.scenario("states", {"a.json": mapping, "other.json": self.mapping("other", "other")})
        state = self.activate(ours)[1]
        identifier = next(item["id"] for item in state["installedMappings"] if item["sourcePath"].endswith("/a.json"))
        self.assertEqual((200, "ok"), self.serve("state"))
        history = self.native("requests")[1]
        self.put_mapping(ours + "/mappings/a.json", mapping)
        self.patch_scenario(ours + "/mappings/a.json", "renamed.json")
        self.delete_scenario(ours + "/mappings/other.json")
        self.assertEqual("Done", next(item["state"] for item in self.native("scenarios")[1]["scenarios"] if item["name"] == name))
        self.assertEqual(mapping["metadata"], self.native("mappings/" + identifier)[1]["metadata"])
        self.assertEqual(history, self.native("requests")[1])
        self.activate(ours)
        self.assertEqual((200, "ok"), self.serve("state"))

    def test_delete_mapping_and_folder_are_addressed_and_keep_prefix_neighbor(self):
        ours = self.scenario("delete", {"a.json": self.mapping("a", "a"), "dir/b.json": self.mapping("b", "b"),
                                       "dir/deep/c.json": self.mapping("c", "c"), "dir-other/d.json": self.mapping("d", "d")})
        state = self.activate(ours)[1]
        ids = {item["sourcePath"]: item["id"] for item in state["installedMappings"]}
        neighbor = self.native("mappings/" + ids[ours + "/mappings/dir-other/d.json"])[1]
        self.assertEqual(204, self.delete_scenario(ours + "/mappings/a.json")[0])
        self.assertEqual(204, self.delete_scenario(ours + "/mappings/dir")[0])
        self.assertEqual([neighbor], self.native("mappings")[1]["mappings"])
        self.assertEqual(ours, self.request("scenarios")[1]["activeScenario"])

    def test_structural_rename_and_delete_clear_runtime_before_finishing_and_keep_journal(self):
        for operation in ["rename", "delete"]:
            for level in ["scenario", "group", "ancestor"]:
                ours = self.scenario(operation + level + "/group/s", {"a.json": self.mapping("active", "active")})
                self.activate(ours); self.serve("active")
                journal = self.native("requests")[1]
                path = ours if level == "scenario" else ours.rsplit("/", 1 if level == "group" else 2)[0]
                if operation == "rename":
                    self.assertEqual(200, self.patch_scenario(path, "moved-" + level)[0])
                else:
                    self.assertEqual(204, self.delete_scenario(path)[0])
                state = self.request("scenarios")[1]
                self.assertIsNone(state["activeScenario"]); self.assertFalse(state["cleanupRequired"])
                self.assertEqual([], self.native("mappings")[1]["mappings"])
                self.assertEqual(journal, self.native("requests")[1])
                self.assertFalse((self.scenarios / path).exists())

    def test_partial_mapping_folder_delete_stops_whole_scenario_and_preserves_remaining_files(self):
        ours = self.scenario("partial", {"dir/a.json": self.mapping("a", "a"),
                                       "dir/b.json": self.mapping("b", "b"),
                                       "dir/c.json": self.mapping("c", "c"),
                                       "outside.json": self.mapping("outside", "outside")})
        state = self.activate(ours)[1]
        directory = self.scenarios / ours / "mappings/dir"
        # Sticky directory: traversal succeeds, removal of the final root-owned file fails.
        entries = list(directory.iterdir())
        blocked = entries[-1]
        for entry in entries[:-1]:
            subprocess.run(["docker", "exec", "--user", "0", self.container, "chown", "65534:65534",
                            "/opt/zeta/workspace/scenarios/" + str(entry.relative_to(self.scenarios))], check=True)
        directory.chmod(0o1777)
        remaining = blocked.read_bytes()
        outside = (self.scenarios / ours / "mappings/outside.json").read_bytes()
        journal = self.native("requests")[1]
        status, error = self.delete_scenario(ours + "/mappings/dir")
        self.assertEqual(500, status, error)
        self.assertEqual("IO_ERROR", error["error"]["code"])
        self.assertTrue(error["deletionStarted"]); self.assertFalse(error["deleted"])
        self.assertIsNone(error["state"]["activeScenario"])
        self.assertFalse(error["state"]["cleanupRequired"])
        self.assertEqual([], error["state"]["installedMappings"])
        self.assertEqual(remaining, blocked.read_bytes())
        self.assertTrue(any(not entry.exists() for entry in entries[:-1]), "Expected a real partial deletion")
        self.assertEqual(outside, (self.scenarios / ours / "mappings/outside.json").read_bytes())
        for item in state["installedMappings"]:
            self.assertEqual(404, self.native("mappings/" + item["id"])[0])
        self.assertEqual(journal, self.native("requests")[1])

if __name__ == "__main__":
    unittest.main(verbosity=2)
