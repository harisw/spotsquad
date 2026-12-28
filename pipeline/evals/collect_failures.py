"""Saves the levels our checks rejected, and counts how often that happens.

uv run --env-file .env python evals/collect_failures.py
"""

import json
import os
from pathlib import Path

from levelgen.adapters.r2_store import R2DraftStore, r2_client
from levelgen.application.runner import level_seed

client = r2_client(
    os.environ["CLOUDFLARE_ACCOUNT_ID"],
    os.environ["R2_ACCESS_KEY_ID"],
    os.environ["R2_SECRET_ACCESS_KEY"],
)
store = R2DraftStore(client, "hidden-object-drafts")

passed_first_time = saved_by_redraw = 0
failed = []
for run_id in store.run_ids():
    run = json.loads(store.load_run(run_id) or "{}")
    for index, level in enumerate(run.get("levels", []), start=1):
        if level["status"] == "LEVEL_STATUS_BUILT":
            pictures = [call for call in level["calls"] if call["capability"] == "image"]
            if len(pictures) == 1:
                passed_first_time += 1
            else:
                saved_by_redraw += 1
        elif level["status"] == "LEVEL_STATUS_REJECTED":
            case = {
                "theme": run["theme"],
                "style": level["style"],
                "difficulty": run["difficulty"],
                "seed": level_seed(int(run.get("seed", 0)), index),
                # "guitar: not found; kite: too big (...)" becomes {"guitar": "not found", ...}
                "rejected": dict(part.split(": ", 1) for part in level["error"].split("; ")),
            }
            failed.append(case)

file = Path(__file__).parent / "failed_levels.json"
file.write_text(json.dumps(failed, indent=2), encoding="utf-8")
print(f"passed first time: {passed_first_time}")
print(f"saved by a redraw: {saved_by_redraw}")
print(f"failed: {len(failed)}")
