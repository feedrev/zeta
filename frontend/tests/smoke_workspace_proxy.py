"""Real Vite proxy + WireMock CRUD smoke tests; project Workspace is never mounted.

Build backend/extensions/zeta-wiremock-extension.jar first.
Run from frontend/: python3 tests/smoke_workspace_proxy.py
Requires Node 22 on PATH, installed frontend dependencies, Python 3 and Docker.
"""
import importlib.util
import json
import os
from pathlib import Path
import shutil
import signal
import socket
import subprocess
import sys
import time
import unittest
import urllib.error
import urllib.parse
import urllib.request

sys.dont_write_bytecode = True
_backend_test = Path(__file__).resolve().parents[2] / "backend/tests/smoke_workspace_api.py"
_spec = importlib.util.spec_from_file_location("backend_smoke", _backend_test)
backend_smoke = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(backend_smoke)


class WorkspaceProxyTest(backend_smoke.WireMockFixture):
    writable = True
    scenarios_writable = True

    @classmethod
    def setUpClass(cls):
        super().setUpClass()
        cls.direct_url = cls.base_url
        frontend = Path(__file__).resolve().parents[1]
        node = shutil.which("node")
        if not node:
            raise RuntimeError("Node 22 must be available on PATH")
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        cls.base_url = "http://127.0.0.1:" + str(port)
        log_path = Path(cls.temporary.name) / "vite.log"
        log = log_path.open("w")
        cls.addClassCleanup(log.close)
        environment = {**os.environ, "ZETA_API_TARGET": cls.direct_url}
        cls.vite = subprocess.Popen([node, str(frontend / "node_modules/vite/bin/vite.js"),
                                     "--host", "127.0.0.1", "--port", str(port), "--strictPort"],
                                    cwd=frontend, env=environment, stdout=log, stderr=subprocess.STDOUT,
                                    start_new_session=True)
        def stop_vite():
            if cls.vite.poll() is None:
                os.killpg(cls.vite.pid, signal.SIGTERM)
                cls.vite.wait(timeout=10)
        cls.addClassCleanup(stop_vite)
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            try:
                with urllib.request.urlopen(cls.base_url + "/__zeta/", timeout=1) as response:
                    if response.status == 200:
                        return
            except OSError:
                if cls.vite.poll() is not None:
                    break
                time.sleep(.2)
        raise RuntimeError("Vite failed to start: " + log_path.read_text())

    def request(self, route, path=None, query=None, method="GET", body=None):
        if query is None:
            query = "" if path is None else "?" + urllib.parse.urlencode({"path": path})
        url = self.base_url + "/__zeta/api/" + route + query
        data = None if body is None else json.dumps(body).encode("utf-8")
        try:
            response = urllib.request.urlopen(urllib.request.Request(url, data=data, method=method,
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            data = response.read().decode("utf-8")
            try:
                data = json.loads(data)
            except json.JSONDecodeError:
                data = {"body": data}
            return response.status, data

    def test_real_lifecycle_switch_put_rename_stop_and_journal_preservation_through_proxy(self):
        route = "files/scenarios"
        self.assertEqual(201, self.request(route, method="POST", body={"path": "proxy-live", "type": "directory"})[0])
        for name in ["a", "b"]:
            self.assertEqual(201, self.request(route, method="POST", body={"path": "proxy-live/" + name, "type": "scenario"})[0])
            path = "proxy-live/" + name + "/mappings/stub.json"
            self.assertEqual(201, self.request(route, method="POST", body={"path": path, "type": "file"})[0])
            content = json.dumps({"request": {"url": "/proxy-live/" + name}, "response": {"body": name}})
            self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.request(route + "/content", method="PUT", body={"path": path, "content": content}))
        try:
            status, state = self.request("scenarios/activate", method="POST", body={"path": "proxy-live/a"})
            self.assertEqual(200, status, state); self.assertEqual("proxy-live/a", state["activeScenario"])
            self.assertFalse(state["cleanupRequired"])
            self.assertEqual(state["activeScenario"], self.request("scenarios")[1]["activeScenario"])
            with urllib.request.urlopen(self.direct_url + "/proxy-live/a", timeout=5) as response:
                self.assertEqual(b"a", response.read())
            status, listing = self.request("requests", query="?scenario=proxy-live%2Fa")
            self.assertEqual(200, status, listing); self.assertEqual(1, listing["total"])
            old_id = listing["requests"][0]["id"]
            content = json.dumps({"request": {"url": "/proxy-live/a"}, "response": {"body": "updated"}})
            path = "proxy-live/a/mappings/stub.json"
            self.assertEqual((200, {"saved": True, "mappingUpdated": True}), self.request(route + "/content", method="PUT", body={"path": path, "content": content}))
            self.assertEqual(200, self.request(route, method="PATCH", body={"path": path, "newName": "renamed.json"})[0])
            self.assertEqual("proxy-live/a", self.request("scenarios")[1]["activeScenario"])
            self.assertEqual(200, self.request(route, method="PATCH", body={"path": "proxy-live/a", "newName": "a-moved"})[0])
            self.assertIsNone(self.request("scenarios")[1]["activeScenario"])
            # PUT and address-specific renames preserve the existing journal entry.
            status, history = self.request("requests/" + old_id)
            self.assertEqual(200, status, history); self.assertEqual("a", history["response"]["body"])
            for name in ["a-moved", "b"]:
                status, state = self.request("scenarios/activate", method="POST", body={"path": "proxy-live/" + name})
                self.assertEqual(200, status, state); self.assertEqual("proxy-live/" + name, state["activeScenario"])
                with urllib.request.urlopen(self.direct_url + "/__admin/requests", timeout=5) as response:
                    self.assertEqual([], json.load(response)["requests"])
                status, missing = self.request("requests/" + old_id)
                self.assertEqual(404, status, missing); self.assertEqual("NOT_FOUND", missing["error"]["code"])
            # Only requests made after the final activation survive the following stop.
            with urllib.request.urlopen(self.direct_url + "/proxy-live/b", timeout=5) as response:
                self.assertEqual(b"b", response.read())
            status, listing = self.request("requests", query="?scenario=proxy-live%2Fb")
            self.assertEqual(200, status, listing); self.assertEqual(1, listing["total"])
            new_id = listing["requests"][0]["id"]
            self.assertNotEqual(old_id, new_id)
            status, state = self.request("scenarios/stop", method="POST")
            self.assertEqual(200, status, state); self.assertIsNone(state["activeScenario"]); self.assertFalse(state["cleanupRequired"])
            status, history = self.request("requests/" + new_id)
            self.assertEqual(200, status, history); self.assertEqual("b", history["response"]["body"])
            with urllib.request.urlopen(self.direct_url + "/__admin/requests", timeout=5) as response:
                self.assertEqual([new_id], [item["id"] for item in json.load(response)["requests"]])
        finally:
            self.request("scenarios/stop", method="POST")
            with urllib.request.urlopen(urllib.request.Request(self.direct_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass

    def test_scenario_delete_proxy_recurses_without_changing_neighbors_responses_or_wiremock_runtime(self):
        import uuid
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/delete-preserved-response"},
                   "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state = {"id": state_id, "scenarioName": "proxy-delete-native", "requiredScenarioState": "Started",
                 "newScenarioState": "ACTIVE", "request": {"method": "GET", "url": "/delete-native-state"},
                 "response": {"status": 200, "body": "active"}}
        for relative in ["proxy-delete-group/a/mappings/deep", "proxy-delete-group/a/aux/deep",
                         "proxy-delete-group/a/empty", "proxy-delete-group/b/mappings", "proxy-delete-solo/mappings",
                         "proxy-delete-neighbor/mappings"]:
            (self.scenarios / relative).mkdir(parents=True)
        for relative, content in [("proxy-delete-group/a/mappings/registered.json", json.dumps(mapping).encode()),
                                  ("proxy-delete-group/a/mappings/deep/mappings", b"ordinary file"),
                                  ("proxy-delete-group/a/aux/deep/readme.txt", b"auxiliary"),
                                  ("proxy-delete-group/b/mappings/stub.json", b"{}"),
                                  ("proxy-delete-solo/mappings/stub.json", b"{}"),
                                  ("proxy-delete-neighbor/mappings/keep.json", b"neighbor")]:
            (self.scenarios / relative).write_bytes(content)
        for path in self.scenarios.rglob("*"):
            if path.is_dir() and path.relative_to(self.scenarios).parts[0].startswith("proxy-delete-"):
                path.chmod(0o777)
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        url = self.direct_url + "/__admin/mappings"
        try:
            for item in [mapping, state]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(item).encode(), method="POST",
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.direct_url + "/delete-native-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertTrue(any(item["state"] == "ACTIVE" for item in before_native["scenarios"]["scenarios"]))
            self.assertEqual(1, len(before_native["requests"]["requests"]))
            before = self.snapshot()
            before_responses = {key: value for key, value in before.items() if key == "__files" or key.startswith("__files/")}
            neighbor = {key: value for key, value in before.items() if key.startswith("scenarios/proxy-delete-neighbor")}
            for path, status, code in [("proxy-delete-group/a/mappings", 400, "INVALID_PATH"),
                                       ("proxy-delete-missing", 404, "NOT_FOUND")]:
                snapshot = self.snapshot()
                actual, error = self.request("files/scenarios", method="DELETE", path=path)
                self.assertEqual(status, actual, error)
                self.assertEqual(code, error["error"]["code"])
                self.assertEqual(snapshot, self.snapshot())
            for path in ["proxy-delete-group/a/mappings/deep/mappings", "proxy-delete-group/a/empty",
                         "proxy-delete-group/a/aux", "proxy-delete-solo", "proxy-delete-group"]:
                self.assertEqual((204, {"body": ""}), self.request("files/scenarios", method="DELETE", path=path))
                self.assertFalse((self.scenarios / path).exists())
                status, tree = self.request("files/scenarios")
                self.assertEqual(200, status, tree)
                self.assertTrue(self.entry(tree["entries"], "proxy-delete-neighbor")["isScenario"])
                current = self.snapshot()
                self.assertEqual(before_responses, {key: value for key, value in current.items() if key == "__files" or key.startswith("__files/")})
                self.assertEqual(neighbor, {key: value for key, value in current.items() if key.startswith("scenarios/proxy-delete-neighbor")})
                self.assertEqual(before_native, {endpoint: native(endpoint) for endpoint in before_native})
        finally:
            for identity in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identity, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.direct_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass

    def test_scenario_patch_proxy_preserves_files_native_mappings_active_state_and_journal(self):
        import uuid
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/patch-preserved-response"},
                   "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state = {"id": state_id, "scenarioName": "proxy-patch-native", "requiredScenarioState": "Started",
                 "newScenarioState": "ACTIVE", "request": {"method": "GET", "url": "/patch-native-state"},
                 "response": {"status": 200, "body": "active"}}
        group = self.scenarios / "proxy-patch-group"
        for path in ["a/mappings/deep", "a/aux/plain", "b/mappings"]:
            (group / path).mkdir(parents=True)
        original = json.dumps(mapping).encode()
        (group / "a/mappings/registered.json").write_bytes(original)
        (group / "a/mappings/deep/keep.txt").write_bytes(b"unchanged")
        (group / "a/readme.txt").write_bytes(b"auxiliary")
        for path in [group, *group.rglob("*")]:
            if path.is_dir(): path.chmod(0o777)
        url = self.direct_url + "/__admin/mappings"
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        try:
            for item in [mapping, state]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(item).encode(), method="POST",
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.direct_url + "/patch-native-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertTrue(any(item["state"] == "ACTIVE" for item in before_native["scenarios"]["scenarios"]))
            self.assertEqual(1, len(before_native["requests"]["requests"]))
            before_responses = {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")}
            for path, name, target in [
                ("proxy-patch-group/a/mappings/registered.json", "renamed.json", "proxy-patch-group/a/mappings/renamed.json"),
                ("proxy-patch-group/a/mappings/deep", "v2", "proxy-patch-group/a/mappings/v2"),
                ("proxy-patch-group/a", "a-v2", "proxy-patch-group/a-v2"),
                ("proxy-patch-group", "proxy-patch-renamed", "proxy-patch-renamed"),
            ]:
                self.assertEqual((200, {"path": target}), self.request("files/scenarios", method="PATCH", body={"path": path, "newName": name}))
                self.assertEqual(before_native, {endpoint: native(endpoint) for endpoint in before_native})
            self.assertEqual(original, (self.scenarios / "proxy-patch-renamed/a-v2/mappings/renamed.json").read_bytes())
            self.assertEqual(b"unchanged", (self.scenarios / "proxy-patch-renamed/a-v2/mappings/v2/keep.txt").read_bytes())
            self.assertTrue((self.scenarios / "proxy-patch-renamed/b/mappings").is_dir())
            for path, name, expected, code in [
                ("proxy-patch-renamed/a-v2/mappings", "new", 400, "INVALID_PATH"),
                ("proxy-patch-renamed/a-v2", "mappings", 400, "INVALID_PATH"),
                ("proxy-patch-renamed/a-v2/aux/plain", "mappings", 400, "INVALID_PATH"),
                ("proxy-patch-renamed", "mappings", 400, "INVALID_PATH"),
                ("proxy-patch-renamed/a-v2", "b", 409, "ALREADY_EXISTS"),
            ]:
                before = self.snapshot()
                status, error = self.request("files/scenarios", method="PATCH", body={"path": path, "newName": name})
                self.assertEqual(expected, status, error)
                self.assertEqual(code, error["error"]["code"])
                self.assertEqual(before, self.snapshot())
            for path, kind in [("proxy-patch-promote", "directory"), ("proxy-patch-promote/plain", "directory"),
                               ("proxy-patch-promote/plain/note.txt", "file")]:
                self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": path, "type": kind})[0])
            self.assertEqual((200, {"path": "proxy-patch-promote/mappings"}), self.request("files/scenarios", method="PATCH", body={"path": "proxy-patch-promote/plain", "newName": "mappings"}))
            status, tree = self.request("files/scenarios")
            self.assertEqual(200, status, tree)
            self.assertTrue(self.entry(tree["entries"], "proxy-patch-promote")["isScenario"])
            self.assertEqual((200, {"path": "proxy-patch-renamed/a-v2/mappings/v2/mappings"}), self.request("files/scenarios", method="PATCH", body={"path": "proxy-patch-renamed/a-v2/mappings/v2/keep.txt", "newName": "mappings"}))
            self.assertEqual(before_responses, {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")})
            self.assertEqual(before_native, {endpoint: native(endpoint) for endpoint in before_native})
        finally:
            for identity in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identity, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.direct_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass

    def test_scenario_post_through_proxy_creates_empty_objects_and_keeps_responses_and_wiremock_unchanged(self):
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
        before_responses = {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")}
        for path, kind in [("proxy-scenario-group", "directory"), ("proxy-scenario-group/deep", "directory"),
                           ("proxy-scenario-root", "scenario"), ("proxy-scenario-group/deep/flow", "scenario"),
                           ("proxy-scenario-group/group.xml", "file"), ("proxy-scenario-root/readme.txt", "file"),
                           ("proxy-scenario-root/aux", "directory"), ("proxy-scenario-root/aux/settings.xml", "file"),
                           ("proxy-scenario-root/mappings/auth", "directory"), ("proxy-scenario-root/mappings/auth/calc.json", "file"),
                           ("proxy-promote", "directory"), ("proxy-promote/mappings", "directory")]:
            self.assertEqual((201, {"path": path, "type": kind}), self.request("files/scenarios", method="POST", body={"path": path, "type": kind}))
            if kind == "file":
                self.assertEqual(b"", (self.scenarios / path).read_bytes())
            if kind == "scenario":
                self.assertTrue((self.scenarios / path / "mappings").is_dir())
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        for path in ["proxy-scenario-root", "proxy-scenario-group/deep/flow", "proxy-promote"]:
            self.assertTrue(self.entry(tree["entries"], path)["isScenario"])
        for path, kind, expected, code in [("mappings", "directory", 400, "INVALID_PATH"),
                                           ("proxy-scenario-root/aux/mappings", "directory", 400, "INVALID_PATH"),
                                           ("proxy-scenario-group/mappings", "directory", 400, "INVALID_PATH"),
                                           ("proxy-scenario-root/nested", "scenario", 400, "INVALID_PATH"),
                                           ("proxy-scenario-root", "scenario", 409, "ALREADY_EXISTS")]:
            before = self.snapshot()
            status, error = self.request("files/scenarios", method="POST", body={"path": path, "type": kind})
            self.assertEqual(expected, status, error)
            self.assertEqual(code, error["error"]["code"])
            self.assertEqual(before, self.snapshot())
        self.assertEqual(before_responses, {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")})
        self.assertEqual(before_native, {name: native(name) for name in before_native})

    def test_scenario_put_proxy_saves_exact_text_without_tree_responses_or_wiremock_runtime_changes(self):
        import uuid
        for path, kind in [("proxy-put", "directory"), ("proxy-put/s", "scenario"),
                           ("proxy-put/s/mappings/calc.json", "file"), ("proxy-put/s/body.xml", "file"),
                           ("proxy-put/s/note.txt", "file"), ("proxy-put/s/any.config", "file")]:
            self.assertEqual(201, self.request("files/scenarios", method="POST", body={"path": path, "type": kind})[0])
        mapping_id, state_id = str(uuid.uuid4()), str(uuid.uuid4())
        mapping = {"id": mapping_id, "request": {"method": "GET", "url": "/proxy-put-preserved"},
                   "response": {"status": 200, "bodyFileName": "payload.xml"}}
        state = {"id": state_id, "scenarioName": "proxy-put-native", "requiredScenarioState": "Started", "newScenarioState": "ACTIVE",
                 "request": {"method": "GET", "url": "/proxy-put-state"}, "response": {"status": 200, "body": "active"}}
        url = self.direct_url + "/__admin/mappings"
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        try:
            for item in [mapping, state]:
                with urllib.request.urlopen(urllib.request.Request(url, data=json.dumps(item).encode(), method="POST",
                                             headers={"Content-Type": "application/json", "X-Zeta-Request": "1"}), timeout=5):
                    pass
            with urllib.request.urlopen(self.direct_url + "/proxy-put-state", timeout=5) as response:
                self.assertEqual(b"active", response.read())
            runtime = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
            self.assertEqual(1, len(runtime["requests"]["requests"]))
            self.assertTrue(any(item["state"] == "ACTIVE" for item in runtime["scenarios"]["scenarios"]))
            responses = {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")}
            tree = self.request("files/scenarios")
            for path, text in [("proxy-put/s/mappings/calc.json", '{"response":{"status":503}}'),
                               ("proxy-put/s/body.xml", "\ufeff<r>Привет 🚀</r>\r\n"),
                               ("proxy-put/s/note.txt", "first\nsecond\rthird\r\n"), ("proxy-put/s/any.config", "")]:
                self.assertEqual((200, {"saved": True, "mappingUpdated": False}),
                                 self.request("files/scenarios/content", method="PUT", body={"path": path, "content": text}))
                self.assertEqual(text.encode("utf-8"), (self.scenarios / path).read_bytes())
                self.assertEqual((200, {"content": text}), self.request("files/scenarios/content", path))
                self.assertEqual(tree, self.request("files/scenarios"))
                self.assertEqual(runtime, {name: native(name) for name in runtime})
                self.assertEqual(responses, {key: value for key, value in self.snapshot().items() if key == "__files" or key.startswith("__files/")})
            original = (self.scenarios / "proxy-put/s/mappings/calc.json").read_bytes()
            status, error = self.request("files/scenarios/content", method="PUT", body={"path": "proxy-put/s/mappings/calc.json", "content": "{invalid JSON"})
            self.assertEqual(422, status, error); self.assertEqual("INVALID_MAPPING", error["error"]["code"]); self.assertFalse(error["saved"])
            self.assertEqual(original, (self.scenarios / "proxy-put/s/mappings/calc.json").read_bytes())
            self.assertEqual(runtime, {name: native(name) for name in runtime})
        finally:
            for identity in [mapping_id, state_id]:
                with urllib.request.urlopen(urllib.request.Request(url + "/" + identity, method="DELETE"), timeout=5):
                    pass
            with urllib.request.urlopen(urllib.request.Request(self.direct_url + "/__admin/requests", method="DELETE"), timeout=5):
                pass

    def test_scenario_content_proxy_reads_exact_json_xml_text_empty_unicode_bom_and_line_endings_without_writes(self):
        folder = self.scenarios / "proxy-read-content"
        folder.mkdir()
        texts = {"data.json": '{"message":"Привет 世界"}\n', "body + файл.xml": "\ufeff<r>Привет</r>\r\n",
                 "note.txt": "first\rsecond\n", "empty.json": "", "any.config": "plain text"}
        for name, text in texts.items():
            (folder / name).write_bytes(text.encode("utf-8"))
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        before = self.snapshot()
        before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
        status, tree = self.request("files/scenarios")
        self.assertEqual(200, status, tree)
        for name, text in texts.items():
            path = "proxy-read-content/" + name
            self.assertEqual({"name": name, "type": "file"}, self.entry(tree["entries"], path))
            self.assertEqual((200, {"content": text}), self.request("files/scenarios/content", path))
        self.assert_error("files/scenarios/content", "proxy-read-content/missing.txt", 404, "NOT_FOUND")
        self.assertEqual(before, self.snapshot())
        self.assertEqual(before_native, {name: native(name) for name in before_native})

    def test_scenario_tree_proxy_returns_full_backend_metadata_without_mutations(self):
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        before_files = self.snapshot()
        before_native = {name: native(name) for name in ["mappings", "scenarios", "requests"]}
        status, body = self.request("files/scenarios")
        self.assertEqual(200, status, body)
        self.assertTrue(self.entry(body["entries"], "team/quote")["isScenario"])
        for path in ["team", "team/quote/mappings", "team/quote/mappings/auth", "team/quote/mappings/auth/mappings"]:
            self.assertFalse(self.entry(body["entries"], path)["isScenario"], path)
        self.assertEqual({"name": "tariff.json", "type": "file"}, self.entry(body["entries"], "team/quote/mappings/tariff.json"))
        status, error = self.request("files/scenarios", query="?path=team")
        self.assertEqual(400, status, error)
        self.assertEqual(before_files, self.snapshot())
        self.assertEqual(before_native, {name: native(name) for name in before_native})

    def test_real_proxy_crud_empty_files_unicode_bom_crlf_and_recursive_delete(self):
        route = "files/responses"
        for path, kind in [("proxy folder", "directory"), ("proxy folder/deep", "directory"),
                           ("proxy folder/deep/body + \u0444\u0430\u0439\u043b.xml", "file")]:
            self.assertEqual((201, {"path": path, "type": kind}), self.request(route, method="POST", body={"path": path, "type": kind}))
        path = "proxy folder/deep/body + \u0444\u0430\u0439\u043b.xml"
        self.assertEqual((200, {"content": ""}), self.request(route + "/content", path))
        text = "\ufeff<r>\u041f\u0440\u0438\u0432\u0435\u0442</r>\r\n"
        self.assertEqual((200, {"saved": True, "mappingUpdated": False}), self.request(route + "/content", method="PUT", body={"path": path, "content": text}))
        self.assertEqual((200, {"path": "proxy folder/deep/result.xml"}), self.request(route, method="PATCH", body={"path": path, "newName": "result.xml"}))
        self.assert_error(route + "/content", path, 404, "NOT_FOUND")
        self.assertEqual((200, {"path": "renamed proxy"}), self.request(route, method="PATCH", body={"path": "proxy folder", "newName": "renamed proxy"}))
        new_path = "renamed proxy/deep/result.xml"
        self.assertEqual((200, {"content": text}), self.request(route + "/content", new_path))
        self.assertEqual(text.encode("utf-8"), (self.responses / new_path).read_bytes())
        status, tree = self.request(route)
        self.assertEqual(200, status)
        self.assertEqual("result.xml", self.entry(tree["entries"], new_path)["name"])
        self.assertEqual((204, {"body": ""}), self.request(route, "renamed proxy", method="DELETE"))
        self.assert_error(route + "/content", new_path, 404, "NOT_FOUND")
        self.assertFalse((self.responses / "renamed proxy").exists())
        status, tree = self.request(route)
        self.assertEqual(200, status)
        self.assertNotIn("renamed proxy", [entry["name"] for entry in tree["entries"]])

    def test_real_proxy_forwards_conflicts_and_backend_error_codes(self):
        for method, body in [("POST", {"path": "payload.xml", "type": "file"}),
                             ("PATCH", {"path": "payload.xml", "newName": "empty"})]:
            status, response = self.request("files/responses", method=method, body=body)
            self.assertEqual(409, status)
            self.assertEqual("ALREADY_EXISTS", response["error"]["code"])
        self.assertEqual(self.xml_text.encode("utf-8"), (self.responses / "payload.xml").read_bytes())
        for path, status, code in [(".", 400, "INVALID_PATH"), ("proxy-missing", 404, "NOT_FOUND")]:
            actual, response = self.request("files/responses", path, method="DELETE")
            self.assertEqual(status, actual)
            self.assertEqual(code, response["error"]["code"])

    def test_proxy_mutations_preserve_scenarios_mappings_and_journal(self):
        def native(endpoint):
            with urllib.request.urlopen(self.direct_url + "/__admin/" + endpoint, timeout=5) as response:
                return json.load(response)
        before = {endpoint: native(endpoint) for endpoint in ["mappings", "scenarios", "requests"]}
        disk_before = {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")}
        self.assertEqual(201, self.request("files/responses", method="POST", body={"path": "proxy-independent.txt", "type": "file"})[0])
        self.assertEqual(200, self.request("files/responses", method="PATCH", body={"path": "proxy-independent.txt", "newName": "proxy-renamed.txt"})[0])
        self.assertEqual(204, self.request("files/responses", "proxy-renamed.txt", method="DELETE")[0])
        self.assertEqual(before, {endpoint: native(endpoint) for endpoint in before})
        self.assertEqual(disk_before, {key: value for key, value in self.snapshot().items() if key.startswith("scenarios/")})


if __name__ == "__main__":
    unittest.main(verbosity=2)
