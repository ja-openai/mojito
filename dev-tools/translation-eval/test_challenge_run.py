"""Offline challenge contracts; no network calls or provider credentials."""

import argparse
import contextlib
import copy
import io
import json
from pathlib import Path
import tempfile
import unittest

import challenge_run as challenge
import strategy_run as core


def fixture():
    return {"version": 1, "locales": ["fr"], "cases": [{
        "id": "visible_action", "kind": "ui", "selected_ids": [11, 12],
        "units": [{"id": 11, "source": "Open", "comment": "", "role": "ORACLE_ROLE"},
                  {"id": 12, "source": "Cancel", "comment": ""}],
        "visible_text": "Request\nOpen\nCancel", "screenshot": "screen.png",
        "visual_spec": {"annotation": "RENDERER_ONLY"},
        "description": "DESCRIPTION_ONLY", "rubric": ["RUBRIC_ONLY"],
        "targets": {"fr": {}}, "previous": {"fr": {}},
        "evidence": [{"id": "meaning", "text": "ORACLE_ACTION", "unit_ids": [11]}],
        "checks": {"fr": {"11": [{"kind": "not_contains", "value": "WRONG", "reason": "Wrong sense"}]}}
    }]}


def plan_for(directory, data=None):
    path = directory / "cases.json"
    core.save(path, data or fixture())
    (directory / "screen.png").write_bytes(b"\x89PNG\r\n\x1a\nsynthetic test payload")
    args = argparse.Namespace(cases=path, model="example-model", effort="high", workers=2,
                              seed=17, max_output_tokens=512)
    plan = challenge.make_plan(args)
    core.save(directory / "plan.json", plan)
    return plan


class FakeClient:
    def __init__(self):
        self.requests = []

    def call(self, method, endpoint, request):
        self.requests.append(request)
        selected = json.loads(request["input"][0]["content"][0]["text"])["selected_ids"]
        response = {"status": "completed", "output": [{"type": "message", "content": [{
            "type": "output_text", "text": json.dumps({"targets": [
                {"tmTextUnitId": i, "target": "Ouvrir" if i == 11 else "Annuler"} for i in selected]})}]}]}
        return {"response": response, "attempts": [{"http_status": 200,
                "usage": {"input_tokens": 10, "output_tokens": 5, "total_tokens": 15}}], "elapsed_seconds": 0.1}


class ChallengeTest(unittest.TestCase):
    def test_fact_and_image_channels_are_separate(self):
        with tempfile.TemporaryDirectory() as temporary:
            plan = plan_for(Path(temporary))
            case = plan["dataset"]["cases"][0]
            requests = {job["arm"]: challenge.request_for(plan, job, case, [11, 12]) for job in plan["jobs"]}
            for arm, request in requests.items():
                text = core.encoded(request).decode()
                self.assertNotIn("RENDERER_ONLY", text)
                self.assertNotIn("DESCRIPTION_ONLY", text)
                self.assertNotIn("RUBRIC_ONLY", text)
                self.assertNotIn("WRONG", text)
                self.assertEqual("ORACLE_ACTION" in text, arm in ("facts", "isolated_review"))
                self.assertEqual("ORACLE_ROLE" in text, arm in ("facts", "isolated_review"))
                self.assertEqual("visible_text" in text, arm != "isolated")
                self.assertEqual("input_image" in text, arm == "screenshot")
            nearby = requests["nearby"]["input"][0]["content"]
            screenshot = requests["screenshot"]["input"][0]["content"]
            self.assertEqual(nearby, screenshot[:-1])

    def test_no_image_is_not_applicable_not_failed_trial(self):
        with tempfile.TemporaryDirectory() as temporary:
            data = fixture()
            data["cases"][0]["screenshot"] = None
            plan = plan_for(Path(temporary), data)
            self.assertEqual(len(plan["jobs"]), 4)
            self.assertEqual(len(plan["not_applicable"]), 1)
            self.assertFalse(any(j["arm"] == "screenshot" for j in plan["jobs"]))

    def test_image_and_runtime_are_frozen(self):
        with tempfile.TemporaryDirectory() as temporary:
            plan = plan_for(Path(temporary))
            core.verify_plan(plan)
            self.assertEqual(set(plan["runtime_hashes"]), {"challenge_run.py", "strategy_run.py"})
            changed = copy.deepcopy(plan)
            changed["images"]["visible_action"]["data_url"] += "x"
            with self.assertRaisesRegex(ValueError, "hash mismatch"):
                core.verify_plan(changed)
            changed["plan_hash"] = core.digest({k: v for k, v in changed.items() if k != "plan_hash"})
            with self.assertRaises(ValueError):
                challenge.verify_plan(changed)

    def test_changed_live_png_does_not_change_frozen_request(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            job = next(j for j in plan["jobs"] if j["arm"] == "screenshot")
            case = plan["dataset"]["cases"][0]
            before = challenge.request_for(plan, job, case, [11, 12])
            (output / "screen.png").write_bytes(b"\x89PNG\r\n\x1a\nchanged after freeze")
            after = challenge.request_for(plan, job, case, [11, 12])
            self.assertEqual(before, after)
            challenge.verify_plan(plan)

    def test_missing_and_invalid_outputs_stay_in_denominator(self):
        class InvalidClient(FakeClient):
            def call(self, method, endpoint, request):
                result = super().call(method, endpoint, request)
                content = result["response"]["output"][0]["content"][0]
                value = json.loads(content["text"])
                value["targets"][0]["tmTextUnitId"] = 99
                content["text"] = json.dumps(value)
                return result
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            nearby = next(j for j in plan["jobs"] if j["arm"] == "nearby")
            result = challenge.execute_job(plan, nearby, output, InvalidClient())
            self.assertEqual(result["status"], "failed")
            self.assertEqual(set(result["unit_errors"]), {"11", "12"})
            with contextlib.redirect_stdout(io.StringIO()):
                summary = challenge.summarize(output)
            self.assertEqual(sum(g["selected"] for g in summary["groups"].values()), 10)
            self.assertEqual(sum(g["execution_failures"] for g in summary["groups"].values()), 10)

    def test_saved_targets_requests_and_parent_must_match(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            baseline_job = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review_job = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            client = FakeClient()
            baseline = challenge.execute_job(plan, baseline_job, output, client)
            reviewed = challenge.execute_job(plan, review_job, output, client)
            bad = copy.deepcopy(baseline)
            bad["targets"]["11"] = "Changed aggregate"
            with self.assertRaisesRegex(ValueError, "provider responses"):
                challenge.verify_saved_result(bad, plan, baseline_job)
            with self.assertRaisesRegex(ValueError, "parent changed"):
                challenge.verify_saved_result(reviewed, plan, review_job, bad)
            bad = copy.deepcopy(baseline)
            bad["calls"][0]["request"]["instructions"] += " changed"
            bad["calls"][0]["request_hash"] = core.digest(bad["calls"][0]["request"])
            with self.assertRaisesRegex(ValueError, "frozen job"):
                challenge.verify_saved_result(bad, plan, baseline_job)

    def test_interrupted_request_is_preserved_without_paid_retry(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            job = next(j for j in plan["jobs"] if j["arm"] == "nearby")
            request = challenge.request_for(plan, job, plan["dataset"]["cases"][0], job["selected_ids"])
            interrupted = {"job_id": job["id"], "plan_hash": plan["plan_hash"], "targets": {},
                           "calls": [{"selected_ids": job["selected_ids"], "request": request,
                                      "request_hash": core.digest(request), "state": "sending"}]}
            core.save(output / "results" / (job["id"] + ".json"), interrupted)
            client = FakeClient()
            reused = challenge.execute_job(plan, job, output, client)
            self.assertEqual(reused, interrupted)
            self.assertFalse(client.requests)

    def test_failed_generation_blocks_review_and_is_not_retried(self):
        class FailingClient(FakeClient):
            def call(self, method, endpoint, request):
                self.requests.append(request)
                raise TimeoutError("synthetic timeout")
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            baseline = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            client = FailingClient()
            result = challenge.execute_job(plan, baseline, output, client)
            self.assertEqual(result["status"], "failed")
            self.assertEqual(set(result["unit_errors"]), {"11", "12"})
            self.assertEqual(challenge.execute_job(plan, baseline, output, client), result)
            reviewed = challenge.execute_job(plan, review, output, client)
            self.assertEqual(reviewed["status"], "blocked")
            self.assertFalse(reviewed["calls"])
            self.assertEqual(len(client.requests), 1)

    def test_review_reuses_exact_candidate_and_counts_pipeline(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            plan = plan_for(output)
            isolated = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            client = FakeClient()
            baseline = challenge.execute_job(plan, isolated, output, client)
            result = challenge.execute_job(plan, review, output, client)
            self.assertEqual(len(client.requests), 3)
            self.assertEqual(result["dependency_result_hash"], core.digest(baseline))
            task = json.loads(client.requests[-1]["input"][0]["content"][0]["text"])
            self.assertEqual(task["candidates"], baseline["targets"])
            challenge.execute_job(plan, isolated, output, client)
            self.assertEqual(len(client.requests), 3)
            with contextlib.redirect_stdout(io.StringIO()):
                summary = challenge.summarize(output)
            stats = next(j for j in summary["jobs"] if j["arm"] == "isolated_review")
            self.assertEqual(stats["pipeline_usage"]["total_tokens"], 45)
            self.assertEqual(sum(g["selected"] for g in summary["groups"].values()), 10)


if __name__ == "__main__":
    unittest.main()
