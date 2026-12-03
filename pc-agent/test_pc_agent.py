import unittest
from jarvis_pc_mcp_agent import Agent


class AgentPolicyTests(unittest.TestCase):
    def test_only_fixed_tools_are_advertised(self):
        names = {tool["name"] for tool in Agent.tools()}
        self.assertEqual(names, {
            "pc.get_status", "pc.list_processes", "pc.open_url",
            "pc.open_app", "pc.discover_apps", "pc.lock_screen", "pc.set_volume", "pc.set_brightness", "pc.memory_save",
            "pc.memory_recall", "pc.memory_list", "pc.memory_forget"
        })

    def test_status_reports_cross_platform_device_capability_fields(self):
        import json
        result = Agent({"apps": {}}).call("pc.get_status", {})
        self.assertFalse(result["isError"])
        payload = json.loads(result["content"][0]["text"])
        self.assertTrue(payload["ok"])
        self.assertIn("architecture", payload)
        self.assertIn("logical_cpu_count", payload)
        self.assertIn("home_disk", payload)
        self.assertIn("memory", payload)
        self.assertIn("capability_notes", payload)

    def test_app_discovery_is_read_only_and_bounded(self):
        import json
        tools = {tool["name"]: tool for tool in Agent.tools()}
        self.assertTrue(tools["pc.discover_apps"]["annotations"]["readOnlyHint"])
        result = Agent({"apps": {}}).call("pc.discover_apps", {"limit": 5})
        self.assertFalse(result["isError"])
        payload = json.loads(result["content"][0]["text"])
        self.assertLessEqual(len(payload["apps"]), 5)
        self.assertIn("launch_policy", payload)

    def test_app_discovery_rejects_invalid_limit(self):
        result = Agent({"apps": {}}).call("pc.discover_apps", {"limit": 1000})
        self.assertTrue(result["isError"])

    def test_system_controls_reject_out_of_range_percentages(self):
        self.assertTrue(Agent({"apps": {}}).call("pc.set_volume", {"percent": 101})["isError"])
        self.assertTrue(Agent({"apps": {}}).call("pc.set_brightness", {"percent": -1})["isError"])
        self.assertTrue(Agent({"apps": {}}).call("pc.set_volume", {"percent": True})["isError"])

    def test_unknown_tool_fails_closed(self):
        result = Agent({"apps": {}}).call("pc.run_shell", {"command": "whoami"})
        self.assertTrue(result["isError"])

    def test_open_url_rejects_non_http_scheme(self):
        result = Agent({"apps": {}}).call("pc.open_url", {"url": "file:///etc/passwd"})
        self.assertTrue(result["isError"])

    def test_open_app_requires_exact_admin_allow_list(self):
        result = Agent({"apps": {}}).call("pc.open_app", {"app": "unlisted"})
        self.assertTrue(result["isError"])

    def test_config_rejects_shell_launcher(self):
        with self.assertRaises(ValueError):
            Agent({"apps": {"bad": ["powershell", "-Command", "whoami"]}})

    def test_read_only_annotations_are_explicit(self):
        tools = {tool["name"]: tool for tool in Agent.tools()}
        self.assertTrue(tools["pc.get_status"]["annotations"]["readOnlyHint"])
        self.assertFalse(tools["pc.open_app"]["annotations"]["readOnlyHint"])
        self.assertFalse(tools["pc.lock_screen"]["annotations"]["readOnlyHint"])

    def test_local_memory_persists_across_agent_instances(self):
        first = Agent({"apps": {}})
        saved = first.call("pc.memory_save", {"content": "User prefers local-only JARVIS memory"})
        self.assertFalse(saved["isError"])
        second = Agent({"apps": {}})
        recalled = second.call("pc.memory_recall", {"query": "local-only memory"})
        self.assertIn("local-only JARVIS memory", recalled["content"][0]["text"])
        self.assertIn("this_pc_only", recalled["content"][0]["text"])

    def test_local_memory_can_be_explicitly_forgotten(self):
        agent = Agent({"apps": {}})
        saved = agent.call("pc.memory_save", {"content": "Temporary memory for deletion test"})
        import json
        memory_id = json.loads(saved["content"][0]["text"])["memory_id"]
        removed = agent.call("pc.memory_forget", {"memory_id": memory_id})
        self.assertIn('"deleted":true', removed["content"][0]["text"])


if __name__ == "__main__":
    unittest.main()
