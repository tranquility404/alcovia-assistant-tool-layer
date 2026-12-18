export type Role = "teen" | "parent" | "coach";

export interface Identity {
  caller_id: string;
  role: Role;
  name: string;
  detail: string;
}

export interface IdentitiesResponse {
  teens: Identity[];
  parents: Identity[];
  coaches: Identity[];
}

export interface ToolSpec {
  name: string;
  description: string;
  parameters: {
    type: string;
    properties?: Record<string, { type: string; description?: string; enum?: string[] }>;
    required?: string[];
    additionalProperties?: boolean;
  };
}

export interface ToolResponseEnvelope {
  ok: boolean;
  data?: unknown;
  error?: { code: string; message: string };
}

export interface AgentStatus {
  configured: boolean;
  model: string;
  now: string;
  timezone: string;
}

export interface ActionLogEntry {
  action: string;
  timestamp: string;
  callerId: string;
  role: string;
  studentId: string;
  details: Record<string, unknown>;
}

export type TraceEvent =
  | { kind: "meta"; caller_id: string; role: string; model: string; conversation_id: string; now: string }
  | { kind: "guardrail_input"; passed: boolean; checks: string[]; blockedReason: string | null }
  | { kind: "tool_call_start"; id: string; tool: string; args: Record<string, unknown>; timestamp: string }
  | {
      kind: "tool_call_result";
      id: string;
      tool: string;
      ok: boolean;
      errorCode: string | null;
      durationMs: number;
      result: ToolResponseEnvelope;
    }
  | { kind: "guardrail_output"; passed: boolean; checks: string[]; redacted: boolean; findings: string | null }
  | { kind: "error"; code: string; message: string };

export interface ChatMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  blocked?: boolean;
  error?: boolean;
  trace?: TraceEvent[];
}
