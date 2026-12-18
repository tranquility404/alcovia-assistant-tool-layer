import type {
  ActionLogEntry,
  AgentStatus,
  IdentitiesResponse,
  Role,
  ToolResponseEnvelope,
  ToolSpec,
} from "./types";

export const API_BASE =
  process.env.NEXT_PUBLIC_API_BASE_URL?.replace(/\/$/, "") || "http://localhost:8000";

export async function fetchTools(): Promise<ToolSpec[]> {
  const res = await fetch(`${API_BASE}/tools`, { cache: "no-store" });
  if (!res.ok) throw new Error(`Failed to load tools (${res.status})`);
  return res.json();
}

export async function fetchIdentities(): Promise<IdentitiesResponse> {
  const res = await fetch(`${API_BASE}/api/identities`, { cache: "no-store" });
  if (!res.ok) throw new Error(`Failed to load identities (${res.status})`);
  return res.json();
}

export async function fetchAgentStatus(): Promise<AgentStatus> {
  const res = await fetch(`${API_BASE}/api/agent/status`, { cache: "no-store" });
  if (!res.ok) throw new Error(`Failed to load agent status (${res.status})`);
  return res.json();
}

export async function fetchActionsLog(): Promise<ActionLogEntry[]> {
  const res = await fetch(`${API_BASE}/api/actions-log`, { cache: "no-store" });
  if (!res.ok) throw new Error(`Failed to load actions log (${res.status})`);
  const data = await res.json();
  return data.entries ?? [];
}

export async function callToolDirect(
  toolName: string,
  callerId: string,
  role: Role,
  args: Record<string, unknown>
): Promise<{ response: ToolResponseEnvelope; durationMs: number }> {
  const start = performance.now();
  const res = await fetch(`${API_BASE}/tools/${encodeURIComponent(toolName)}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ caller_id: callerId, role, args }),
  });
  const durationMs = Math.round(performance.now() - start);
  const response: ToolResponseEnvelope = await res.json();
  return { response, durationMs };
}

export async function resetDataset(): Promise<ToolResponseEnvelope> {
  const res = await fetch(`${API_BASE}/reset`, { method: "POST" });
  return res.json();
}

export async function streamAgentMessage(
  params: {
    callerId: string;
    role: Role;
    message: string;
    conversationId: string;
  },
  onEvent: (eventName: string, payload: Record<string, unknown>) => void,
  signal?: AbortSignal
): Promise<void> {
  const res = await fetch(`${API_BASE}/api/agent/stream`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      caller_id: params.callerId,
      role: params.role,
      message: params.message,
      conversation_id: params.conversationId,
    }),
    signal,
  });

  if (!res.ok || !res.body) {
    throw new Error(`Stream request failed (${res.status})`);
  }

  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });

    const chunks = buffer.split(/\r?\n\r?\n/);
    buffer = chunks.pop() ?? "";

    for (const chunk of chunks) {
      if (!chunk.trim()) continue;
      let eventName = "message";
      const dataLines: string[] = [];
      for (const line of chunk.split(/\r?\n/)) {
        if (line.startsWith("event:")) {
          eventName = line.slice(6).trim();
        } else if (line.startsWith("data:")) {
          dataLines.push(line.slice(5).trim());
        }
      }
      if (dataLines.length === 0) continue;
      try {
        const parsed = JSON.parse(dataLines.join("\n"));
        onEvent(eventName, parsed);
      } catch {
        onEvent(eventName, { raw: dataLines.join("\n") });
      }
    }
  }
}
