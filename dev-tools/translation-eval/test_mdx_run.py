"""Offline experiment accounting and input-contract tests; never call a provider."""

import argparse
import contextlib
import copy
import importlib.util
import io
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest import mock

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("mdx_eval_tests", HERE / "mdx_run.py")
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


def completed(targets):
    return {"response": {"status": "completed", "usage": {"input_tokens": 20, "output_tokens": 10, "total_tokens": 30},
                         "output": [{"type": "message", "content": [{"type": "output_text", "text": json.dumps({"targets": targets})}]}]},
            "elapsed_seconds": 2, "started_unix_seconds": 100, "finished_unix_seconds": 102}


def fake_bridge(command, payload):
    def units(source):
        return [{"id": name, "name": name, "source": text, "type": "paragraph", "depth": 0, "line": index * 3 + 2}
                for index, (name, text) in enumerate(re.findall(r"/\* mojito-id: ([\w.]+) \*/\}\n([^\n]+)", source))]
    if payload["command"] == "extract":
        return {"valid": True, "documents": [{**item, "units": units(item["content"]), "slots": []} for item in payload["documents"]]}
    if payload["command"] == "validate_document":
        before, after = units(payload["source"]), units(payload["candidate"])
        if [item["name"] for item in before] != [item["name"] for item in after]:
            return {"valid": False, "error": "changed identity"}
        return {"valid": True, "content": payload["candidate"], "targets": [{**a, "target": b["source"]} for a, b in zip(before, after)]}
    if any("<script" in target for target in payload["targets"].values()):
        return {"valid": False, "error": "unsupported structure"}
    content = payload["source"]
    for item in units(content):
        content = content.replace(item["source"], payload["targets"][item["name"]])
    return {"valid": True, "content": content}


class MdxEvalTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name)
        documents = []
        for name in ("one", "two"):
            content = "\n\n".join(f"{{/* mojito-id: {name}.p{index} */}}\nSource passage {name} {index}." for index in range(6)) + "\n"
            (self.directory / f"{name}.mdx").write_text(content)
            documents.append({"id": name, "path": f"{name}.mdx", "checks": {"fr": [{"name": f"{name}.p0", "kind": "not_regex", "value": "LEAK_MARKER", "reason": "Evaluation-only criterion"}], "ja": []}, "rubric": ["RUBRIC_LEAK_MARKER"]})
        self.cases = self.directory / "manifest.json"
        self.cases.write_text(json.dumps({"version": 1, "locales": ["ja", "fr"], "documents": documents}))
        self.args = argparse.Namespace(cases=self.cases, bridge="fake-bridge", locales="ja,fr", model="offline-model",
                                       effort="medium", repetitions=1, max_output_tokens=4096)
        self.bridge = mock.patch.object(runner, "bridge", side_effect=fake_bridge)
        self.bridge.start()
        self.addCleanup(self.bridge.stop)
        self.hashes = mock.patch.object(runner, "source_hashes", return_value={"offline": "stable"})
        self.hashes.start()
        self.addCleanup(self.hashes.stop)

    def plan(self):
        return runner.make_plan(self.args)

    def summarize(self, plan, results=None):
        output = self.directory / "results"
        output.mkdir(exist_ok=True)
        runner.save(output / "plan.json", plan)
        for job_id, result in (results or {}).items():
            runner.save(output / (job_id + ".json"), result)
        with contextlib.redirect_stdout(io.StringIO()):
            summary = runner.summarize(output)
        return output, summary

    def test_extracts_both_current_production_prompt_blocks(self):
        prompt = runner.current_prompt()
        self.assertIn("You are a professional translator.", prompt)
        self.assertIn("Before returning the final translation:", prompt)
        self.assertIn("do not merge neighboring text", prompt)

    def test_prompt_composition_drift_is_rejected(self):
        path = self.directory / "Prompt.java"
        path.write_text(runner.PROMPT_SOURCE.read_text().replace("return prompt + TRANSLATION_QUALITY_INSTRUCTIONS;", "return prompt;"))
        with mock.patch.object(runner, "PROMPT_SOURCE", path):
            with self.assertRaisesRegex(ValueError, "composition changed"):
                runner.current_prompt()

    def test_matrix_is_108_requests_and_168_unit_outputs(self):
        plan = self.plan()
        self.assertEqual(len(plan["jobs"]), 108)
        self.assertEqual(sum(len(job["case_ids"]) for job in plan["jobs"]), 168)
        self.assertEqual(set(job["arm"] for job in plan["jobs"]), set(runner.ARMS))
        self.assertEqual(plan["contract"]["concurrency"], 2)
        self.assertEqual(plan["contract"]["max_http_attempts_per_request"], 3)

    def test_generation_has_no_rubric_checks_or_reference_targets(self):
        for job in self.plan()["jobs"]:
            payload = json.dumps(job["request"])
            self.assertNotIn("RUBRIC_LEAK_MARKER", payload)
            self.assertNotIn("Evaluation-only criterion", payload)
            self.assertNotIn("LEAK_MARKER", payload)
            self.assertNotIn("existingTarget", json.loads(job["request"]["input"][0]["content"][0]["text"]))

    def test_unknown_reference_field_is_rejected(self):
        manifest = json.loads(self.cases.read_text())
        manifest["documents"][0]["referenceTargets"] = {"fr": "held-out answer"}
        self.cases.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(ValueError, "reference translations"):
            self.plan()

    def test_baseline_and_prompt_ablations_differ_only_as_declared(self):
        plan = self.plan()
        prompts = plan["prompts"]
        self.assertEqual(prompts["current_asset"], prompts["isolated"])
        self.assertEqual(prompts["ordered_document"], prompts["source_document"])
        self.assertEqual(prompts["joint_document"], prompts["ordered_document"])
        self.assertEqual(prompts["joint_editorial"], prompts["joint_document"] + "\n\n" + runner.EDITORIAL_SUFFIX)
        chosen = {job["arm"]: job for job in plan["jobs"] if job["document_id"] == "one" and job["locale"] == "fr"}
        self.assertEqual(chosen["joint_document"]["request"]["input"], chosen["joint_editorial"]["request"]["input"])
        inputs = {arm: json.loads(job["request"]["input"][0]["content"][0]["text"]) for arm, job in chosen.items()}
        self.assertEqual(inputs["isolated"]["textUnitsToTranslate"][0]["relatedStrings"], [])
        self.assertEqual(len(inputs["current_asset"]["textUnitsToTranslate"][0]["relatedStrings"]), 5)
        self.assertEqual(len(inputs["ordered_document"]["documentContext"]["blocks"]), 6)
        self.assertIn("source", inputs["source_document"]["documentContext"])
        self.assertNotIn("textUnitsToTranslate", inputs["whole_mdx"])

    def test_asset_context_uses_name_order_java_utf16_and_stop_at_first_overflow(self):
        current = {"name": "z", "tmTextUnitId": 9, "source": "current"}
        units = [current, {"name": "b", "tmTextUnitId": 2, "source": "second"},
                 {"name": "a", "tmTextUnitId": 1, "source": "😀" * 4986}]
        self.assertEqual(runner.java_length("😀"), 2)
        self.assertEqual(runner.asset_context(units, current), [])
        units[-1]["source"] = "first"
        self.assertEqual([item["source"] for item in runner.asset_context(units, current)], ["first", "second"])

    def test_larger_matrix_is_rejected_before_execution(self):
        self.args.repetitions = 2
        with self.assertRaisesRegex(ValueError, "120 logical requests"):
            self.plan()

    def test_missing_outputs_remain_in_every_denominator(self):
        output, summary = self.summarize(self.plan())
        self.assertEqual(len(summary["rows"]), 168)
        self.assertEqual(sum(row["structural_passed"] for row in summary["rows"]), 0)
        self.assertTrue(all(group["total_units"] == 6 and group["execution_failures"] == 6 for group in summary["groups"].values()))
        self.assertEqual(list((output / "localized").iterdir()), [])
        self.assertTrue((output / "report.html").exists())

    def test_incomplete_and_wrong_ids_cannot_pass(self):
        plan = self.plan()
        job = next(job for job in plan["jobs"] if job["arm"] == "joint_document")
        result = completed([{"tmTextUnitId": case_id, "target": "Traduction."} for case_id in job["case_ids"]])
        result["response"]["status"] = "incomplete"
        document = next(document for document in plan["dataset"]["documents"] if document["id"] == job["document_id"])
        self.assertIsNotNone(runner.parse_output(job, result, document, ["fake-bridge"])[1])
        wrong = completed([{"tmTextUnitId": 9999, "target": "Traduction."}])
        self.assertIsNotNone(runner.parse_output(job, wrong, document, ["fake-bridge"])[1])

    def test_valid_joint_asset_writes_localized_and_blind_candidates_with_separate_key(self):
        plan = self.plan()
        job = next(job for job in plan["jobs"] if job["arm"] == "joint_document")
        result = completed([{"tmTextUnitId": case_id, "target": "Traduction."} for case_id in job["case_ids"]])
        result["request_hash"] = job["request_hash"]
        output, summary = self.summarize(plan, {job["id"]: result})
        valid = [group for group in summary["groups"].values() if group["localized_file"]]
        self.assertEqual(len(valid), 1)
        self.assertEqual(valid[0]["reported_tokens"]["total_tokens"], 30)
        self.assertEqual(valid[0]["sum_request_seconds"], 2)
        self.assertIn("Traduction.", (output / valid[0]["localized_file"]).read_text())
        blind = (output / "blind-review.json").read_text()
        self.assertNotIn('"arm"', blind)
        self.assertNotIn("joint_document", blind)
        self.assertIn('"arm"', (output / "review-key.json").read_text())

    def test_invalid_structure_cannot_write_a_localized_asset(self):
        plan = self.plan()
        job = next(job for job in plan["jobs"] if job["arm"] == "joint_document")
        result = completed([{"tmTextUnitId": case_id, "target": "<script>bad</script>"} for case_id in job["case_ids"]])
        result["request_hash"] = job["request_hash"]
        output, summary = self.summarize(plan, {job["id"]: result})
        self.assertFalse(any(group["localized_file"] for group in summary["groups"].values()))
        actual = [row for row in summary["rows"] if row["target"]]
        self.assertEqual(len(actual), 6)
        self.assertTrue(all(not row["structural_passed"] for row in actual))
        self.assertEqual(list((output / "localized").iterdir()), [])

    def test_whole_document_identity_changes_fail(self):
        plan = self.plan()
        job = next(job for job in plan["jobs"] if job["arm"] == "whole_mdx")
        document = next(document for document in plan["dataset"]["documents"] if document["id"] == job["document_id"])
        candidate = document["content"].replace("mojito-id:", "renamed-id:")
        result = completed([])
        result["response"]["output"][0]["content"][0]["text"] = json.dumps({"mdx": candidate})
        targets, error = runner.parse_output(job, result, document, ["fake-bridge"])
        self.assertEqual(targets, {})
        self.assertIsNotNone(error)

    def test_changed_tools_and_cached_response_hash_are_rejected(self):
        plan = self.plan()
        output, _ = self.summarize(plan)
        with mock.patch.object(runner, "source_hashes", return_value={"changed": "yes"}):
            with self.assertRaisesRegex(ValueError, "tools changed"):
                runner.summarize(output)
        job = plan["jobs"][0]
        runner.save(output / (job["id"] + ".json"), {"request_hash": "different"})
        with self.assertRaisesRegex(ValueError, "hash mismatch"):
            runner.execute(job, output)

    def test_model_is_required_before_output_is_created(self):
        output = self.directory / "must-not-exist"
        with mock.patch("sys.argv", ["mdx_run.py", "plan", "--out", str(output)]):
            with contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as error:
                    runner.main()
        self.assertEqual(error.exception.code, 2)
        self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
