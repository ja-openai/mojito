"""Offline assessment-integrity tests using invented translations and fake transport."""

import contextlib
import copy
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import strategy_judge as judge


def translation_response(targets):
    return {"status": "completed", "output": [{"type": "message", "content": [
        {"type": "output_text", "text": json.dumps({"targets": [
            {"tmTextUnitId": int(unit_id), "target": target} for unit_id, target in targets.items()
        ]})}
    ]}]}


def source_fixture(directory):
    case = {
        "id": "window_controls", "kind": "resource_bundle", "selected_ids": [11, 12],
        "units": [
            {"id": 11, "source": "Open", "comment": "", "section": "window", "role": "button"},
            {"id": 12, "source": "Close", "comment": "", "section": "window", "role": "button"},
            {"id": 13, "source": "Window", "comment": "", "section": "window", "role": "heading"},
        ],
        "targets": {"fr": {"13": "Fenêtre"}}, "previous": {"fr": {}},
        "evidence": [{"id": "window-actions", "text": "The buttons open and close a window.", "unit_ids": [11, 12]}],
        "rubric": ["Preserve the action meaning of both buttons."],
    }
    jobs = [
        {"id": f"window_controls-fr-{arm}-1", "case_id": case["id"], "locale": "fr",
         "arm": arm, "repetition": 1, "selected_ids": [11, 12]}
        for arm in ("isolated", "inline", "file")
    ]
    plan = {"dataset": {"version": 1, "locales": ["fr"], "cases": [case]}, "jobs": jobs}
    plan["plan_hash"] = judge.experiment.digest(plan)
    judge.experiment.save(directory / "plan.json", plan)
    for job in jobs:
        targets = {"11": "Ouvrir", "12": "Fermer" if job["arm"] != "file" else "Clore"}
        request = {"input": "Synthetic window-control translation request"}
        groups = [[11], [12]] if job["arm"] == "isolated" else [[11, 12]]
        result = {
            "status": "completed", "plan_hash": plan["plan_hash"], "targets": targets,
            "calls": [{"selected_ids": ids, "request": request, "request_hash": judge.experiment.digest(request),
                       "result": {"response": translation_response({str(i): targets[str(i)] for i in ids})}}
                      for ids in groups],
        }
        judge.experiment.save(directory / "results" / (job["id"] + ".json"), result)
    return plan


def assessment(candidate_ids=("C01",), unit_ids=(11, 12)):
    return [
        {"candidate_id": candidate_id, "units": [
            {"id": unit_id, "severity": "none", "category": "none", "uncertain": False, "reason": ""}
            for unit_id in unit_ids
        ]}
        for candidate_id in candidate_ids
    ]


def response(candidates):
    return {"status": "completed", "output": [{"type": "message", "content": [
        {"type": "output_text", "text": json.dumps({"candidates": candidates})}
    ]}]}


def job_fixture():
    request = {"input": "Synthetic blinded assessment"}
    return {
        "id": "window_controls-fr-1", "case_id": "window_controls", "locale": "fr",
        "unit_ids": [11, 12], "request": request,
        "request_hash": judge.experiment.digest(request),
        "blind_key": {"C01": [{"job_id": "window_controls-fr-inline-1", "arm": "inline"}]},
    }


class JudgeContractTest(unittest.TestCase):
    def test_accepts_complete_assessment_without_requiring_order(self):
        expected = assessment(("C02", "C01"), (12, 11))
        self.assertEqual(judge.validate_assessment(response(expected), ["C01", "C02"], [11, 12]), expected)

    def test_requires_exact_candidate_and_unit_membership(self):
        for candidates in (
            assessment(()), assessment(("C01", "C01")), assessment(("C02",)),
            assessment(unit_ids=(11,)), assessment(unit_ids=(11, 11)), assessment(unit_ids=(11, 99)),
        ):
            with self.subTest(candidates=candidates), self.assertRaises(ValueError):
                judge.validate_assessment(response(candidates), ["C01"], [11, 12])
        # bool is an int subclass, but must never count as unit ID 1.
        with self.assertRaises(ValueError):
            judge.validate_assessment(response(assessment(unit_ids=(True,))), ["C01"], [1])

    def test_rejects_invalid_assessment_fields(self):
        mutations = [
            {"severity": "excellent"}, {"severity": "major", "category": "invented"},
            {"reason": None}, {"reason": 5}, {"uncertain": "false"},
            {"severity": "none", "category": "accuracy"},
            {"severity": "major", "category": "none"},
        ]
        for mutation in mutations:
            candidates = assessment()
            candidates[0]["units"][0].update(mutation)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                judge.validate_assessment(response(candidates), ["C01"], [11, 12])

    def test_rejects_incomplete_and_errored_responses(self):
        for mutation in ({"status": "incomplete"}, {"error": {"code": "synthetic_error"}}):
            value = response(assessment())
            value.update(mutation)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                judge.validate_assessment(value, ["C01"], [11, 12])

    def test_anonymizes_and_deduplicates_without_losing_members(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source_fixture(directory)
            plan = judge.make_plan(directory, "example-model", "medium")
            self.assertEqual(plan, judge.make_plan(directory, "example-model", "medium"))
            self.assertEqual(len(plan["jobs"]), 1)
            job = plan["jobs"][0]
            self.assertEqual(len(job["blind_key"]), 2)
            members = [member for group in job["blind_key"].values() for member in group]
            self.assertEqual({m["arm"] for m in members}, {"isolated", "inline", "file"})
            payload = json.loads(job["request"]["input"][0]["content"][0]["text"])
            self.assertEqual(len(payload["candidates"]), 2)
            self.assertEqual({c["candidate_id"] for c in payload["candidates"]}, set(job["blind_key"]))
            self.assertTrue(all(set(c) == {"candidate_id", "targets"} for c in payload["candidates"]))
            self.assertNotIn("job_id", json.dumps(payload))
            self.assertNotIn('"arm"', json.dumps(payload))
            self.assertEqual(payload["scope"]["existing_reference_targets"], {"13": "Fenêtre"})

    def test_fails_on_source_plan_and_saved_request_changes(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            modified = copy.deepcopy(source)
            modified["dataset"]["cases"][0]["units"][0]["source"] = "Changed"
            judge.experiment.save(directory / "plan.json", modified)
            with self.assertRaisesRegex(ValueError, "plan hash mismatch"):
                judge.make_plan(directory, "example-model", "medium")
            judge.experiment.save(directory / "plan.json", source)
            path = directory / "results" / (source["jobs"][0]["id"] + ".json")
            result = judge.experiment.read(path)
            result["calls"][0]["request"]["input"] = "Changed request"
            judge.experiment.save(path, result)
            with self.assertRaisesRegex(ValueError, "request hash mismatch"):
                judge.make_plan(directory, "example-model", "medium")

    def test_fails_on_foreign_or_invalid_completed_candidates(self):
        for mutation in (None, "", "   ", 17, {"unexpected": "object"}):
            with tempfile.TemporaryDirectory() as temporary, self.subTest(target=mutation):
                directory = Path(temporary)
                source = source_fixture(directory)
                path = directory / "results" / (source["jobs"][0]["id"] + ".json")
                result = judge.experiment.read(path)
                result["targets"]["11"] = mutation
                judge.experiment.save(path, result)
                with self.assertRaisesRegex(ValueError, "target membership"):
                    judge.make_plan(directory, "example-model", "medium")
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            path = directory / "results" / (source["jobs"][0]["id"] + ".json")
            result = judge.experiment.read(path)
            result["plan_hash"] = "different-plan"
            judge.experiment.save(path, result)
            with self.assertRaises(ValueError):
                judge.make_plan(directory, "example-model", "medium")

    def test_tracks_failed_and_missing_generation(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            first, second = source["jobs"][:2]
            (directory / "results" / (first["id"] + ".json")).unlink()
            judge.experiment.save(directory / "results" / (second["id"] + ".json"), {"status": "failed"})
            plan = judge.make_plan(directory, "example-model", "medium")
            self.assertEqual(plan["excluded_execution_failures"], [
                {"job_id": first["id"], "status": "missing"},
                {"job_id": second["id"], "status": "failed"},
            ])
            self.assertEqual(len(plan["jobs"]), 1)

    def test_reconstructs_candidates_and_rejects_changed_aggregate(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            path = directory / "results" / (source["jobs"][0]["id"] + ".json")
            result = judge.experiment.read(path)
            self.assertEqual(judge.verified_candidate_targets(result, [11, 12]), {"11": "Ouvrir", "12": "Fermer"})
            result["targets"]["11"] = "Modification sans réponse enregistrée"
            judge.experiment.save(path, result)
            with self.assertRaisesRegex(ValueError, "differ from saved provider responses"):
                judge.make_plan(directory, "example-model", "medium")

    def test_completed_aggregate_cannot_hide_missing_duplicate_or_failed_calls(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            path = directory / "results" / (source["jobs"][0]["id"] + ".json")
            original = judge.experiment.read(path)
            variants = []
            missing = copy.deepcopy(original)
            missing["calls"].pop()
            variants.append(missing)
            duplicate = copy.deepcopy(original)
            duplicate["calls"].append(copy.deepcopy(duplicate["calls"][0]))
            variants.append(duplicate)
            incomplete = copy.deepcopy(original)
            incomplete["calls"][0]["result"]["response"]["status"] = "incomplete"
            variants.append(incomplete)
            errored = copy.deepcopy(original)
            errored["calls"][0]["result"]["response"]["error"] = {"code": "synthetic_error"}
            variants.append(errored)
            invalid_ids = copy.deepcopy(original)
            invalid_ids["calls"][0]["selected_ids"] = [True]
            variants.append(invalid_ids)
            for value in variants:
                with self.subTest(value=value), self.assertRaises(ValueError):
                    judge.verified_candidate_targets(value, [11, 12])

    def test_provider_response_requires_exact_call_membership(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            source = source_fixture(directory)
            path = directory / "results" / (source["jobs"][0]["id"] + ".json")
            result = judge.experiment.read(path)
            result["calls"][0]["result"]["response"] = translation_response({"11": "Ouvrir", "99": "Autre"})
            judge.experiment.save(path, result)
            with self.assertRaisesRegex(ValueError, "invalid provider response"):
                judge.make_plan(directory, "example-model", "medium")

    def test_reuses_saved_calls_and_rejects_different_request(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            job = job_fixture()
            client = mock.Mock()
            client.call.return_value = {"response": response(assessment()), "attempts": []}
            first = judge.execute(job, output, client)
            self.assertEqual(first["status"], "completed")
            self.assertEqual(judge.execute(job, output, client), first)
            client.call.assert_called_once()
            other = {**job, "request_hash": "different-request"}
            with self.assertRaisesRegex(ValueError, "request changed"):
                judge.execute(other, output, client)

    def test_transport_exception_is_saved_without_detail_and_not_retried(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            job = job_fixture()
            client = mock.Mock()
            client.call.side_effect = OSError("Do not retain this transport detail")
            result = judge.execute(job, output, client)
            self.assertEqual(result["status"], "failed")
            self.assertEqual(result["error"], "OSError")
            self.assertNotIn("transport detail", json.dumps(result))
            self.assertEqual(judge.execute(job, output, client), result)
            client.call.assert_called_once()

    def test_summary_fans_out_deduplicated_judgments_but_counts_call_usage_once(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            run = directory / "generation"
            output = directory / "assessment"
            source_fixture(run)
            plan = judge.make_plan(run, "example-model", "medium")
            job = plan["jobs"][0]
            client = mock.Mock()
            client.call.return_value = {
                "response": response(assessment(job["blind_key"])),
                "attempts": [{"usage": {"input_tokens": 20, "output_tokens": 10, "total_tokens": 30}}],
            }
            judge.execute(job, output, client)
            with contextlib.redirect_stdout(io.StringIO()):
                summary = judge.summarize(plan, output)
            self.assertEqual(len(summary["rows"]), 6)
            self.assertEqual(len(summary["usage"]), 1)
            self.assertEqual(summary["usage"][0]["total_tokens"], 30)
            self.assertFalse(summary["human_adjudicated"])
            self.assertEqual(summary["failed_assessments"], [])

    def test_summary_rejects_foreign_cache_and_retains_missing_packet(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            job = job_fixture()
            plan = {"jobs": [job], "excluded_execution_failures": [{"job_id": "failed-generation", "status": "failed"}]}
            with contextlib.redirect_stdout(io.StringIO()):
                summary = judge.summarize(plan, output)
            self.assertEqual(summary["rows"], [])
            self.assertEqual(summary["failed_assessments"], [{"packet": job["id"], "status": "missing", "candidate_count": 1}])
            self.assertEqual(summary["excluded_execution_failures"], plan["excluded_execution_failures"])
            judge.experiment.save(output / "results" / (job["id"] + ".json"), {"request_hash": "foreign", "status": "failed"})
            with self.assertRaisesRegex(ValueError, "request hash mismatch"):
                judge.summarize(plan, output)

    def test_raw_assessment_directory_must_be_external_including_symlinks(self):
        with self.assertRaises(ValueError):
            judge.external(Path(judge.__file__).resolve().parent / "runs")
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            judge.external(directory)
            link = directory / "checkout-link"
            link.symlink_to(Path(judge.__file__).resolve().parents[2], target_is_directory=True)
            with self.assertRaises(ValueError):
                judge.external(link / "ignored-results")


if __name__ == "__main__":
    unittest.main()
