"""Latency of POST /api/ai/answer for the eval questions, asked twice (cold, then again).

    JWT_SECRET=... python scripts/bench_answers.py [base_url]
"""
import json
import os
import statistics
import sys
import time
import uuid
from pathlib import Path

import httpx
import jwt

base = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8090"
now = int(time.time())
token = jwt.encode({"iss": "supportos-auth", "sub": str(uuid.uuid4()), "role": "CUSTOMER", "iat": now, "exp": now + 3600},
                   os.environ["JWT_SECRET"], algorithm="HS256")
questions = [q["q"] for q in json.loads((Path(__file__).parents[1] / "data/eval/questions.json").read_text())]

with httpx.Client(base_url=base, headers={"Authorization": f"Bearer {token}"}, timeout=30) as client:
    for label in ("first ask", "second ask"):
        times, hits = [], 0
        for q in questions:
            t = time.perf_counter()
            body = client.post("/api/ai/answer", json={"question": q}).raise_for_status().json()
            times.append((time.perf_counter() - t) * 1000)
            hits += body["signals"].get("cache") == "hit"
        times.sort()
        p95 = times[int(len(times) * 0.95) - 1]
        print(f"{label:10}  p50 {statistics.median(times):7.1f} ms  p95 {p95:7.1f} ms  cache hits {hits}/{len(questions)}")
