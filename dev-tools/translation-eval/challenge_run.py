#!/usr/bin/env python3
"""Synthetic visual/semantic challenge supplement; external artifacts, explicit model."""

import argparse
import base64
import concurrent.futures
import hashlib
import json
import os
from pathlib import Path
import random
import time

import strategy_run as core

ARMS = ("isolated", "nearby", "screenshot", "facts", "isolated_review")


def runtime_hashes():
    return {path.name: hashlib.sha256(path.read_bytes()).hexdigest()
            for path in (Path(__file__), Path(core.__file__))}


def verify_plan(plan):
    core.verify_plan(plan)
    for image in plan["images"].values():
        prefix, encoded = image["data_url"].split(",", 1)
        data = base64.b64decode(encoded, validate=True)
        if prefix != "data:image/png;base64" or hashlib.sha256(data).hexdigest() != image["sha256"]:
            raise ValueError("Frozen screenshot hash mismatch")


def output_groups(job):
    return [[i] for i in job["selected_ids"]] if job["arm"] == "isolated" else [job["selected_ids"]]


def make_plan(args):
    dataset = core.read(args.cases)
    core.validate_dataset(dataset)
    jobs, images, skipped = [], {}, []
    for case in dataset["cases"]:
        visible = case.get("visible_text")
        if not isinstance(visible, (str, list)) or not visible:
            raise ValueError("Each challenge needs visible_text")
        if isinstance(visible, list) and any(not isinstance(t, str) for t in visible):
            raise ValueError("visible_text lists must contain only strings")
        if case.get("screenshot"):
            path = Path(case["screenshot"])
            path = path if path.is_absolute() else args.cases.parent / path
            data = path.read_bytes()
            if not data.startswith(b"\x89PNG\r\n\x1a\n") or len(data) > 10 * 1024 * 1024:
                raise ValueError("Screenshot must be a PNG no larger than 10 MiB")
            images[case["id"]] = {"sha256": hashlib.sha256(data).hexdigest(),
                                  "data_url": "data:image/png;base64," + base64.b64encode(data).decode()}
        for locale in dataset["locales"]:
            key = f"{case['id']}-{locale}"
            for arm in ARMS:
                if arm == "screenshot" and case["id"] not in images:
                    skipped.append({"case_id": case["id"], "locale": locale, "arm": arm,
                                    "reason": "not applicable: no authored screenshot"})
                    continue
                jobs.append({"id": f"{key}-{arm}-1", "case_id": case["id"], "locale": locale,
                             "arm": arm, "scope_key": key, "repetition": 1,
                             "selected_ids": case["selected_ids"],
                             "dependency": f"{key}-isolated-1" if arm == "isolated_review" else None})
    random.Random(args.seed).shuffle(jobs)
    plan = {"version": 1, "experiment": "visual_semantic_challenges", "dataset": dataset,
            "dataset_hash": core.digest(dataset), "images": images, "jobs": jobs,
            "not_applicable": skipped, "model": args.model, "effort": args.effort,
            "workers": args.workers, "seed": args.seed, "max_output_tokens": args.max_output_tokens,
            "prompt": core.COMMON, "schema": core.SCHEMA, "generation_task": core.GENERATION,
            "review_task": core.REVIEW, "runtime_hashes": runtime_hashes(),
            "script_hash": runtime_hashes()[Path(__file__).name],
            "pricing": {"input": None, "cached_input": None, "output": None, "search_per_thousand": None}}
    plan["plan_hash"] = core.digest(plan)
    return plan


def request_for(plan, job, case, selected, candidates=None):
    task = {"task": plan["review_task"] if candidates is not None else plan["generation_task"],
            "locale": job["locale"], "selected_ids": selected}
    if candidates is not None:
        task["candidates"] = {str(i): candidates[str(i)] for i in selected}
    mandatory = {"selected_units": [{"id": u["id"], "source": u["source"], "comment": u.get("comment")}
                                   for u in case["units"] if u["id"] in selected]}
    content = [{"type": "input_text", "text": core.encoded(task).decode()},
               {"type": "input_text", "text": core.encoded(mandatory).decode()}]
    if job["arm"] != "isolated":
        content.append({"type": "input_text", "text": core.encoded({"visible_text": case["visible_text"]}).decode()})
    if job["arm"] in ("facts", "isolated_review"):
        content.append({"type": "input_text", "text": core.encoded({"usage_context": core.scope(case, job["locale"])}).decode()})
    if job["arm"] == "screenshot":
        content.append({"type": "input_image", "image_url": plan["images"][case["id"]]["data_url"], "detail": "high"})
    return {"model": plan["model"], "instructions": plan["prompt"],
            "input": [{"role": "user", "content": content}], "reasoning": {"effort": plan["effort"]},
            "text": {"verbosity": "low", "format": {"type": "json_schema", "name": "targets", "strict": True, "schema": plan["schema"]}},
            "max_output_tokens": plan["max_output_tokens"], "store": False, "service_tier": "default"}


def verify_saved_result(result, plan, job, dependency=None):
    core.verify_result(result, plan["plan_hash"])
    if result.get("job_id") != job["id"]:
        raise ValueError("Saved result job mismatch")
    if job["dependency"] and result.get("calls"):
        if dependency is None or core.digest(dependency) != result.get("dependency_result_hash"):
            raise ValueError("Saved review parent changed or missing")
    case = next(c for c in plan["dataset"]["cases"] if c["id"] == job["case_id"])
    groups, combined = output_groups(job), {}
    if len(result.get("calls", [])) > len(groups):
        raise ValueError("Unexpected extra saved calls")
    for group, call in zip(groups, result.get("calls", [])):
        expected = request_for(plan, job, case, group, dependency["targets"] if dependency else None)
        if call["selected_ids"] != group or call["request"] != expected:
            raise ValueError("Saved request differs from frozen job")
        returned = call.get("result", {})
        targets, error = core.parse_targets(returned.get("response", {}), group)
        if not error and not returned.get("error"):
            combined.update(targets)
        elif result.get("status") == "completed":
            raise ValueError("Completed result contains a failed call")
    if combined != result.get("targets", {}):
        raise ValueError("Saved targets differ from provider responses")
    if result.get("status") == "completed" and set(combined) != set(map(str, job["selected_ids"])):
        raise ValueError("Completed result misses selected units")


def execute_job(plan, job, output, client):
    path = output / "results" / (job["id"] + ".json")
    if path.exists():
        result = core.read(path)
        dependency_path = output / "results" / ((job["dependency"] or "none") + ".json")
        dependency = core.read(dependency_path) if job["dependency"] and dependency_path.exists() else None
        verify_saved_result(result, plan, job, dependency)
        return result
    result = {"job_id": job["id"], "plan_hash": plan["plan_hash"], "started_at": time.time(),
              "calls": [], "targets": {}, "unit_errors": {}, "setup_wait_seconds": 0}
    started, dependency = time.monotonic(), None
    try:
        case = next(c for c in plan["dataset"]["cases"] if c["id"] == job["case_id"])
        if job["dependency"]:
            dependency = core.read(output / "results" / (job["dependency"] + ".json"))
            parent_job = next(j for j in plan["jobs"] if j["id"] == job["dependency"])
            verify_saved_result(dependency, plan, parent_job)
            if dependency.get("status") != "completed":
                raise ValueError("baseline missing or failed; review blocked")
            result["dependency_result_hash"] = core.digest(dependency)
        for selected in output_groups(job):
            request = request_for(plan, job, case, selected, dependency["targets"] if dependency else None)
            entry = {"selected_ids": selected, "request": request, "request_hash": core.digest(request), "state": "sending"}
            result["calls"].append(entry)
            core.save(path, result)
            entry["result"] = client.call("POST", "/responses", request)
            entry["state"] = "returned"
            targets, error = core.parse_targets(entry["result"].get("response", {}), selected)
            if error:
                result["unit_errors"].update({str(i): entry["result"].get("error", error) for i in selected})
            else:
                result["targets"].update(targets)
            core.save(path, result)
        result["status"] = "failed" if result["unit_errors"] else "completed"
    except Exception as error:
        result["status"] = "blocked" if job["dependency"] and not result["calls"] else "failed"
        result["error"] = str(error) if isinstance(error, ValueError) else type(error).__name__
        result["unit_errors"].update({str(i): result["error"] for i in job["selected_ids"] if str(i) not in result["targets"]})
    result["scope_wall_seconds"] = time.monotonic() - started
    result["finished_at"] = time.time()
    result["request_latency_sum_seconds"] = sum(c.get("result", {}).get("elapsed_seconds", 0) for c in result["calls"])
    if dependency:
        result["pipeline_active_seconds"] = dependency.get("scope_wall_seconds", 0) + result["scope_wall_seconds"]
        result["pipeline_wall_seconds"] = result["finished_at"] - dependency["started_at"]
    core.save(path, result)
    return result


def summarize(output):
    plan = core.read(output / "plan.json")
    verify_plan(plan)
    for job in plan["jobs"]:
        path = output / "results" / (job["id"] + ".json")
        if path.exists():
            dependency_path = output / "results" / ((job["dependency"] or "none") + ".json")
            dependency = core.read(dependency_path) if job["dependency"] and dependency_path.exists() else None
            verify_saved_result(core.read(path), plan, job, dependency)
    summary = core.summarize(output)
    summary["not_applicable"] = plan["not_applicable"]
    summary["comparability_note"] = "Compare screenshot quality only on matching visual cases/locales; absent images are not failed trials."
    core.save(output / "summary.json", summary)
    with (output / "report.md").open("a") as report:
        report.write(f"\nScreenshot cells not applicable: {len(summary['not_applicable'])}. " + summary["comparability_note"] + "\n")
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("plan", "run", "summarize"))
    parser.add_argument("--cases", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--model")
    parser.add_argument("--effort")
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--seed", type=int, default=2026110601)
    parser.add_argument("--max-output-tokens", type=int, default=8192)
    args = parser.parse_args()
    core.validate_output_path(args.out)
    if args.command == "summarize":
        summarize(args.out)
        return
    if not args.model or not args.effort:
        parser.error("Explicit --model and --effort are required")
    if not 1 <= args.workers <= 4 or not 128 <= args.max_output_tokens <= 32768:
        parser.error("Use 1–4 workers and 128–32768 output tokens")
    path = args.out / "plan.json"
    if path.exists():
        plan = core.read(path)
        verify_plan(plan)
        if (plan["model"], plan["effort"], plan["workers"]) != (args.model, args.effort, args.workers):
            parser.error("Settings differ from frozen plan")
        if plan["runtime_hashes"] != runtime_hashes():
            parser.error("Runner changed after plan freeze; use another output directory")
    else:
        plan = make_plan(args)
        core.save(path, plan)
    print(f"Frozen {len(plan['jobs'])} challenge jobs; {len(plan['not_applicable'])} screenshot cells not applicable.", flush=True)
    if args.command == "run":
        if not os.environ.get("OPENAI_API_KEY"):
            parser.error("OPENAI_API_KEY required")
        with concurrent.futures.ThreadPoolExecutor(max_workers=plan["workers"]) as pool:
            for dependent in (False, True):
                futures = [pool.submit(execute_job, plan, job, args.out, core.Client()) for job in plan["jobs"] if bool(job["dependency"]) == dependent]
                for future in concurrent.futures.as_completed(futures):
                    result = future.result()
                    print(result["job_id"], result.get("status", "interrupted"), flush=True)
        summarize(args.out)


if __name__ == "__main__":
    main()
