"""Offline contract tests; fake transport only, no credentials or provider calls."""
import argparse
import contextlib
import copy
import io
import json
from pathlib import Path
import runpy
import tempfile
import types
import unittest
from unittest import mock

HERE = Path(__file__).resolve().parent
runner = types.SimpleNamespace(**runpy.run_path(str(HERE / "strategy_run.py"), run_name="strategy_tests"))


def dataset():
    return {"version": 1, "locales": ["fr"], "cases": [{"id": "actions", "kind": "bundle",
        "description": "Synthetic example", "selected_ids": [1, 2],
        "units": [{"id": 1, "source": "Open", "comment": "Label", "section": "main", "role": "action"},
                  {"id": 2, "source": "Close", "comment": None, "section": "main", "role": "action"},
                  {"id": 3, "source": "Window", "comment": None, "section": "main"}],
        "targets": {"fr": {"3": "Fenêtre"}}, "previous": {"fr": {"1": {"source": "Open", "target": "Ouvert"}}},
        "evidence": [{"id": "meaning", "text": "The buttons open and close a window.", "unit_ids": [1, 2]}],
        "checks": {"fr": {"1": [{"kind": "contains", "value": "Ouvrir", "reason": "Action"}],
                            "2": [{"kind": "not_contains", "value": "Closed", "reason": "Locale"}]}},
        "rubric": "Evaluation only, never send this."}]}


def make_plan(directory, arms="isolated,inline,isolated_review,file,search"):
    path = directory / "cases.json"
    runner.save(path, dataset())
    args = argparse.Namespace(cases=path, model="synthetic-model", effort="medium", arms=arms,
        case_ids=None, locales=None, repetitions=1, seed=11, workers=4, max_output_tokens=512,
        input_per_million=None, cached_input_per_million=None, output_per_million=None, search_per_thousand=None)
    plan = runner.make_plan(args)
    runner.save(directory / "plan.json", plan)
    return plan


def completed(ids):
    return {"status": "completed", "usage": {"input_tokens": 20, "output_tokens": 5, "total_tokens": 25,
        "input_tokens_details": {"cached_tokens": 4}, "output_tokens_details": {"reasoning_tokens": 2}},
        "output": [{"type": "message", "content": [{"type": "output_text", "text": json.dumps({"targets": [
            {"tmTextUnitId": i, "target": "Ouvrir" if i == 1 else "Fermer"} for i in ids]})}]}]}


class FakeClient:
    def __init__(self, fail=False):
        self.requests = []
        self.fail = fail

    def call(self, method, endpoint, payload=None, **kwargs):
        self.requests.append((method, endpoint, payload))
        if self.fail:
            return {"error": "HTTP 400", "attempts": [{"http_status": 400, "elapsed_seconds": 0.1}], "elapsed_seconds": 0.1}
        task = json.loads(payload["input"][0]["content"][0]["text"])
        body = completed(task["selected_ids"])
        return {"response": body, "attempts": [{"http_status": 200, "usage": body["usage"], "elapsed_seconds": 0.1}], "elapsed_seconds": 0.1}


class StrategyTest(unittest.TestCase):
    def test_shared_upload_readiness_and_owned_cleanup(self):
        class ResourcesClient:
            def __init__(self):
                self.calls = []

            def call(self, method, endpoint, payload=None, **kwargs):
                self.calls.append((method, endpoint, payload, kwargs))
                if endpoint == "/files":
                    response = {"id": "file-offline"}
                elif endpoint == "/vector_stores":
                    response = {"id": "store-offline"}
                elif endpoint.endswith("/files?limit=100"):
                    response = {"data": [{"id": "file-offline", "status": "completed"}], "has_more": False}
                elif method == "GET":
                    response = {"status": "completed", "file_counts": {"total": 1, "completed": 1, "in_progress": 0, "failed": 0}}
                else:
                    response = {"deleted": True}
                return {"response": response, "attempts": [{"http_status": 200}], "elapsed_seconds": 0.1}

        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "file,search")
            client = ResourcesClient()
            file_job = next(j for j in plan["jobs"] if j["arm"] == "file")
            search_job = next(j for j in plan["jobs"] if j["arm"] == "search")
            runner.ensure_resources(plan, file_job, directory, client)
            resources = runner.ensure_resources(plan, search_job, directory, client)
            runner.ensure_resources(plan, search_job, directory, client)
            self.assertTrue(resources["ready"])
            self.assertEqual(len(client.calls), 4)
            self.assertIn(plan["scope_texts"]["actions-fr"].encode(), client.calls[0][3]["binary"])
            request = runner.request_for(plan, search_job, plan["dataset"]["cases"][0], [1, 2], resources)
            self.assertEqual(request["tool_choice"], {"type": "file_search"})
            self.assertEqual(request["include"], ["file_search_call.results"])
            resources["unrelated_file_id"] = "not-created-here"
            runner.save(directory / "resources" / "actions-fr.json", resources)
            runner.cleanup(directory, client)
            runner.cleanup(directory, client)
            self.assertEqual([(x[0], x[1]) for x in client.calls[4:]], [
                ("DELETE", "/vector_stores/store-offline"), ("DELETE", "/files/file-offline")])
            with self.assertRaisesRegex(ValueError, "cleaned up"):
                runner.ensure_resources(plan, file_job, directory, client)

    def test_file_capability_failure_does_not_fallback_to_inline(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "file")
            client = FakeClient(fail=True)
            result = runner.execute_job(plan, plan["jobs"][0], directory, client)
            self.assertEqual(result["status"], "failed")
            self.assertEqual([r[1] for r in client.requests], ["/files"])
            self.assertEqual(set(result["unit_errors"]), {"1", "2"})

    def test_saved_request_and_review_dependency_mutation_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "isolated_review")
            baseline = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            result = runner.execute_job(plan, baseline, directory, FakeClient())
            runner.execute_job(plan, review, directory, FakeClient())
            changed = copy.deepcopy(result)
            changed["calls"][0]["request"]["instructions"] = "Changed"
            with self.assertRaisesRegex(ValueError, "request hash"):
                runner.verify_result(changed, plan["plan_hash"])
            result["targets"]["1"] = "Changed after review"
            runner.save(directory / "results" / (baseline["id"] + ".json"), result)
            with self.assertRaisesRegex(ValueError, "baseline changed"):
                runner.summarize(directory)

    def test_plan_hash_detects_prompt_or_fixture_mutation(self):
        with tempfile.TemporaryDirectory() as temporary:
            plan = make_plan(Path(temporary))
            runner.verify_plan(plan)
            plan["prompt"] += "changed"
            with self.assertRaisesRegex(ValueError, "hash mismatch"):
                runner.verify_plan(plan)

    def test_answers_do_not_enter_scope_and_selected_references_rejected(self):
        data = dataset()
        runner.validate_dataset(data)
        text = runner.encoded(runner.scope(data["cases"][0], "fr")).decode()
        self.assertNotIn("Evaluation only", text)
        self.assertNotIn("checks", text)
        self.assertIn("stale_previous_versions", text)
        data["cases"][0]["targets"]["fr"]["1"] = "Held out"
        with self.assertRaisesRegex(ValueError, "leak"):
            runner.validate_dataset(data)

    def test_output_exact_membership_and_incomplete_rejected(self):
        for ids in ([1], [1, 1], [1, 2, 3], [True, 2]):
            values, error = runner.parse_targets(completed(ids), [1, 2])
            self.assertTrue(error)
            self.assertFalse(values)
        body = completed([1, 2])
        body["status"] = "incomplete"
        self.assertTrue(runner.parse_targets(body, [1, 2])[1])

    def test_inline_and_file_scope_are_identical_no_oracle_leak(self):
        with tempfile.TemporaryDirectory() as temporary:
            plan = make_plan(Path(temporary))
            case = plan["dataset"]["cases"][0]
            inline = next(j for j in plan["jobs"] if j["arm"] == "inline")
            file_job = next(j for j in plan["jobs"] if j["arm"] == "file")
            request = runner.request_for(plan, inline, case, [1, 2])
            self.assertEqual(request["input"][0]["content"][2]["text"], plan["scope_texts"]["actions-fr"])
            file_request = runner.request_for(plan, file_job, case, [1, 2], {"file_id": "local-test"})
            self.assertEqual(file_request["instructions"], request["instructions"])
            self.assertEqual(file_request["text"], request["text"])
            isolated = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            isolated_text = runner.encoded(runner.request_for(plan, isolated, case, [1])).decode()
            self.assertNotIn("stale_previous_versions", isolated_text)
            self.assertNotIn("buttons open", isolated_text)

    def test_review_reuses_exact_baseline_and_accounts_pipeline(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "isolated_review")
            client = FakeClient()
            baseline = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            saved = runner.execute_job(plan, baseline, directory, client)
            reviewed = runner.execute_job(plan, review, directory, client)
            self.assertEqual(len(client.requests), 3)
            self.assertEqual(reviewed["dependency_result_hash"], runner.digest(saved))
            task = json.loads(client.requests[-1][2]["input"][0]["content"][0]["text"])
            self.assertEqual(task["candidates"], saved["targets"])
            runner.execute_job(plan, baseline, directory, client)
            self.assertEqual(len(client.requests), 3)
            with contextlib.redirect_stdout(io.StringIO()):
                summary = runner.summarize(directory, directory / "public-summary.json")
            review_stats = next(j for j in summary["jobs"] if j["arm"] == "isolated_review")
            self.assertEqual(review_stats["pipeline_usage"]["total_tokens"], 75)
            public = (directory / "public-summary.json").read_text()
            self.assertNotIn("synthetic-model", public)
            self.assertNotIn("Ouvrir", public)
            self.assertNotIn(plan["dataset_hash"], public)

    def test_output_must_be_external_and_public_export_is_opt_in(self):
        with self.assertRaisesRegex(ValueError, "outside the repository"):
            runner.validate_output_path(HERE / "runs" / "forbidden")
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            runner.validate_output_path(directory)
            make_plan(directory, "inline")
            with contextlib.redirect_stdout(io.StringIO()):
                runner.summarize(directory)
            self.assertFalse((directory / "public-summary.json").exists())

    def test_cost_requires_explicit_rates_and_keeps_uncertainty(self):
        usage = runner.usage_of({"calls": [{"result": {"attempts": [{"http_status": 500},
            {"usage": completed([1])["usage"]}]}}]})
        self.assertEqual(usage["usage_unavailable_attempts"], 1)
        self.assertIsNone(runner.cost_estimate(usage, {})["known_usage_estimate"])
        cost = runner.cost_estimate(usage, {"input": 2, "cached_input": 1, "output": 8})
        self.assertAlmostEqual(cost["known_usage_estimate"], 0.000076)
        self.assertFalse(cost["complete"])
        usage["cache_write_input_tokens"] = 8
        self.assertIsNone(runner.cost_estimate(usage, {"input": 2, "cached_input": 1, "output": 8})["known_usage_estimate"])

    def test_chunked_groups_only_selected_ids_and_uses_section_context(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "chunked")
            case = plan["dataset"]["cases"][0]
            job = plan["jobs"][0]
            self.assertEqual(runner.selected_groups(case, job), [[1, 2]])
            request = runner.request_for(plan, job, case, [1, 2])
            context = json.loads(request["input"][0]["content"][2]["text"])
            self.assertEqual([u["id"] for u in context["units"]], [1, 2, 3])
            result = runner.execute_job(plan, job, directory, FakeClient())
            self.assertEqual(set(result["targets"]), {"1", "2"})
            self.assertEqual(len(result["calls"]), 1)
            case["units"][1]["section"] = "other"
            self.assertEqual(runner.selected_groups(case, job), [[1], [2]])
            del case["units"][0]["section"]
            del case["units"][1]["section"]
            self.assertEqual(runner.selected_groups(case, job), [[1], [2]])

    def test_resource_preparation_deduplicates_before_timed_jobs(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "file,search")
            prepared = []
            def fake_prepare(plan, job, output, client):
                prepared.append(job["arm"])
            with mock.patch.dict(runner.prepare_resources.__globals__, {"ensure_resources": fake_prepare}):
                runner.prepare_resources(plan, directory)
            self.assertEqual(prepared, ["search"])
            self.assertEqual(plan["workers"], 4)
            self.assertTrue(plan["prepare_resources_before_timing"])

    def test_wrong_indexed_file_is_not_ready(self):
        class ResourcesClient:
            def call(self, method, endpoint, payload=None, **kwargs):
                if endpoint == "/files":
                    response = {"id": "file-owned"}
                elif endpoint == "/vector_stores":
                    response = {"id": "store-owned"}
                elif endpoint.endswith("/files?limit=100"):
                    response = {"data": [{"id": "file-different", "status": "completed"}], "has_more": False}
                else:
                    response = {"status": "completed", "file_counts": {"total": 1, "completed": 1, "in_progress": 0, "failed": 0}}
                return {"response": response, "attempts": [{"http_status": 200}]}
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "search")
            state = runner.ensure_resources(plan, plan["jobs"][0], directory, ResourcesClient())
            self.assertFalse(state.get("ready", False))
            self.assertIn("membership", state["store_error"])

    def test_failed_and_missing_jobs_remain_in_denominator(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            plan = make_plan(directory, "isolated,inline,isolated_review")
            baseline = next(j for j in plan["jobs"] if j["arm"] == "isolated")
            review = next(j for j in plan["jobs"] if j["arm"] == "isolated_review")
            client = FakeClient(fail=True)
            runner.execute_job(plan, baseline, directory, client)
            runner.execute_job(plan, review, directory, client)
            self.assertEqual(len(client.requests), 2)
            with contextlib.redirect_stdout(io.StringIO()):
                summary = runner.summarize(directory)
            self.assertEqual(sum(g["selected"] for g in summary["groups"].values()), 6)
            self.assertEqual(sum(g["execution_failures"] for g in summary["groups"].values()), 6)
            self.assertEqual(sum(g["checked"] for g in summary["groups"].values()), 6)

    def test_timeout_does_not_retry_uncertain_paid_call(self):
        client = runner.Client()
        with mock.patch.dict("os.environ", {"OPENAI_API_KEY": "offline-only"}), mock.patch("urllib.request.urlopen", side_effect=TimeoutError()):
            result = client.call("POST", "/responses", {})
        self.assertEqual(len(result["attempts"]), 1)
        self.assertTrue(result["attempts"][0]["paid_outcome_uncertain"])

    def test_retriable_http_error_is_preserved_on_success(self):
        import urllib.error
        error = urllib.error.HTTPError("https://example.com", 429, "rate", {}, io.BytesIO(b'{"error":{"type":"rate_limit"}}'))
        response = mock.MagicMock()
        response.__enter__.return_value = response
        response.status = 200
        response.read.return_value = json.dumps(completed([1])).encode()
        with mock.patch.dict("os.environ", {"OPENAI_API_KEY": "offline-only"}), mock.patch("urllib.request.urlopen", side_effect=[error, response]), mock.patch("time.sleep"):
            result = runner.Client().call("POST", "/responses", {})
        self.assertEqual([a["http_status"] for a in result["attempts"]], [429, 200])
        self.assertNotIn("error", result)


if __name__ == "__main__":
    unittest.main()
