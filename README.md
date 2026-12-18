# Alcovia Assistant Tool Layer

HTTP tool service for Alcovia's AI assistant, built as a **Java 21 / Spring Boot 4.2.1** modular monolith (Spring Modulith 2.2.0 + Spring AI 2.1.1), plus my add-ons: a streaming AI agent (`ai` module using the OpenAI Responses API) and a Next.js test console (`frontend/`)

## Live Demo

- **Frontend (Vercel · Next.js 16):** https://alcovia-assistant-tool-layer.vercel.app
- **Backend API (Heroku · Java 21 / Spring Boot 4.2.1):** https://alcovia-assistant-tools-33f241cf3f20.herokuapp.com

## Quick start (one command)

```bash
cd backend && mvn spring-boot:run
```

Starts on `http://localhost:8000` with zero database or API key required. Exposes:
- `GET /tools` — model-facing tool names, descriptions, and JSON Schemas
- `POST /tools/{tool_name}` — `{ "caller_id", "role", "args" }` → `{ "ok", "data" | "error" }`
- `POST /reset` — restores original `data/` state and deletes `actions_log.jsonl`

Run tests (including Spring Modulith boundary verification):

```bash
cd backend && mvn test
```

### My add ons: AI streaming agent & Next.js test console

```bash
# 1. Add your OpenAI-compatible key to backend/.env (see backend/.env.example) or export it
export OPENAI_API_KEY=your-key   # optional: OPENAI_BASE_URL, OPENAI_MODEL, OPENAI_REASONING_EFFORT
cd backend && mvn spring-boot:run

# 2. Start frontend
cd frontend && npm install && npm run dev   # http://localhost:3000
```

Without `OPENAI_API_KEY`, the **Tool playground** and **Action log** tabs work fully, and **Agent stream** still executes input guardrails live.

## Architecture

Single Maven project with verified module boundaries (`ModularityTest`):

```mermaid
flowchart TD
    FE["Next.js Console (frontend/)"] --> API["api (REST endpoints)"]
    FE --> AI["ai (Responses API + guardrails + SSE)"]
    API --> TOOLS["tools (registry + 8 handlers)"]
    API --> DATA["data (DataStore + actions_log.jsonl)"]
    AI --> TOOLS
    AI --> AUTHZ["authz (identity + visibility)"]
    AI --> DATA
    TOOLS --> AUTHZ
    TOOLS --> POLICY["policy (rules + meta.json clock)"]
    TOOLS --> FAQ["faq (audience filter + dedup search)"]
    FAQ --> AUTHZ
    FAQ --> DATA
    AUTHZ --> DATA
    POLICY --> DATA
```

### Request & Streaming Flow

```mermaid
sequenceDiagram
    participant U as User / Next.js UI
    participant AI as ai (AgentService)
    participant G as AgentGuardrails
    participant M as OpenAI Responses API
    participant T as ToolRegistry (8 tools)
    participant A as authz / policy / faq
    participant D as DataStore

    U->>AI: POST /api/agent/stream (caller_id, role, message)
    AI->>A: authenticateCaller(caller_id, role)
    AI-->>U: SSE meta
    AI->>G: inspectInput(caller, message)
    AI-->>U: SSE guardrail_input
    alt Input blocked
        AI-->>U: SSE token + done (blocked: true)
    else Input passed
        AI->>M: Prompt + server-bound @Tool definitions
        loop Tool calls (if needed)
            M-->>AI: Invoke tool (args only, no caller_id/role)
            AI-->>U: SSE tool_call_start
            AI->>T: invokeWithCaller(tool, caller, args)
            T->>A: Check ownership, rules & visibility
            A->>D: Read normalized data / mutate + append actions_log.jsonl
            T-->>AI: ok/data or error
            AI-->>U: SSE tool_call_result (latency + JSON)
            AI->>M: Return tool result
        end
        M-->>AI: Streamed tokens
        AI-->>U: SSE token chunks
        AI->>G: inspectOutput(caller, fullText)
        AI-->>U: SSE guardrail_output + done
    end
```

- `data` — loads & normalizes `data/*.json` once into a thread-safe in-memory store (`ReentrantReadWriteLock`), appends writes to `actions_log.jsonl`, handles `reset()`.
- `authz` — single source of truth for identity verification (`caller_id` must exist in the exact table matching `role`), mutual student-link checks, and field/audience visibility.
- `policy` — single source of truth for `meta.json` `now`, IST classification, reschedule rules, and roadmap/progress conflict checks.
- `faq` — audience-filtered, deduplicated (newest `updated_at`) FAQ search with coverage/relevance cutoffs.
- `tools` — `ToolRegistry` auto-discovers all 8 `ToolHandler` beans; each declares its `ToolSpec` next to `execute()` so `GET /tools` and `POST /tools/{name}` cannot drift.
- `api` — thin HTTP layer mapping `ToolException` to `{ "ok": false, "error": { "code", "message" } }`.
- `ai` — my add-on Spring AI `ChatClient` (OpenAI Responses API) + per-request `@Tool` wrapper bound to server-side `Caller` (model cannot spoof `caller_id`/`role`) + input/output guardrails + SSE event stream (`POST /api/agent/stream`).

## What I Found in the Data

- **Fixed clock (`meta.json`):** `now` is `2026-12-21T10:00:00+05:30` (`Asia/Kolkata`).
- **Messy identities & dates:** `ST011` is `" aarav khanna"` (leading space, lowercase, shares first name with `ST003` `"Aarav Mehta"`); `L010` uses lowercase `"st003"`; `L006` (`17/12/2026`), `L023` (`07/12/2026`), and `L042` (`09/11/2026`) use `DD/MM/YYYY`.
- **Sessions:** `S057` is duplicated identically; `S006` (`2026-12-15`) is past despite `status: "scheduled"`; `S007` (`2026-12-21T06:00:00Z` = `11:30 IST`, 1.5h away) and `S008` (`2026-12-20T12:30:00Z`) are UTC; `S009` is future `cancelled`; `S011` has `null` notes; `S068` (`ST015`) falls inside the winter break (`2027-01-03`).
- **Privacy & injection traps:** `students.json` has `phone` numbers; `S010` `internal_note` contains a prompt injection asking for all parents' phone numbers; `S012` `internal_note` says *"Do not share with family; flag to coach"*; `F020` and `F021` have `audience: "internal"`.
- **Conflicts & gaps:** `ST015` (joined `2026-12-14`) has no roadmap and no logs; `ST013` is `paused`; `L057` (`2026-12-18`) says `ST002`'s prototype is still pending while roadmap `ST002-G1-M2` (`2026-12-01`) says `done`; `F017` (`2026-09-01`: 12h, 3/mo) supersedes `F002` (24h, 2/mo); `F018` (`2026-07-15`: 14d pro-rata) supersedes `F003` (30d full refund).
- **Split-coach family & co-parents:** `P004` has `ST005` (`C01`) and `ST006` (`C02`); `ST008` has both `P006` and `P007`.

## Assumptions & Key Decisions

1. **Auth vs. authorization:** Per the brief, `caller_id`/`role` are assumed authenticated upstream — no login/JWT layer is added (that would break automated tests). The service strictly verifies `(caller_id, role)` against the data tables and enforces ownership everywhere.
2. **Latest policies enforced:** `reschedule_session` enforces `F017` (≥12h notice before current and target time, max 3 reschedules/student/month in IST from `actions_log.jsonl`), `F016` (blocks moves into `2026-12-30`–`2027-01-03`), status/past checks, and mentor + student overlap checks. Missing timezone offsets return `needs_clarification`.
3. **Internal notes & phone numbers:** `phone` and `parent_ids` are never returned. `internal_note` is omitted completely for `teen`/`parent` and returned only to `coach`. `S010`'s prompt injection is never sent to families.
4. **Honest conflicts & gaps:** `ST015` `get_roadmap` returns `not_found` (`get_progress` returns `entries: []`). `ST002` `get_roadmap` preserves the stored milestone status and appends a `warnings` entry flagging `L057`. Unmatched or restricted FAQ queries return `results: []` instead of a nearest guess.
5. **Server-derived coach ID & strict args:** `escalate_to_coach` always derives `coach_id` from the student record; unexpected extra arguments (e.g. spoofed `coach_id` or `role`) are rejected with `invalid_request`.
6. **Existing winter-break session `S068`:** Preserved in `list_sessions` as stored (no silent deletion); new reschedules into the winter break are refused.

---

Built with 💖 by Aman Verma. Hope you like it.
