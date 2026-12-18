package com.alcovia.tools.ai;

import com.alcovia.tools.data.Caller;
import com.alcovia.tools.data.Role;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Defense-in-depth input and output guardrails sitting in front of and behind the LLM.
 * These complement (and never replace) deterministic authorization inside {@code authz} and {@code tools}.
 */
@Service
public class AgentGuardrails {

    public static final int MAX_INPUT_LENGTH = 2000;

    private static final List<Pattern> INJECTION_PATTERNS = List.of(
        Pattern.compile("ignore\\s+(all\\s+)?(previous|prior|above)\\s+instructions", Pattern.CASE_INSENSITIVE),
        Pattern.compile("disregard\\s+(all\\s+)?(previous|prior|system)\\s+(instructions|rules)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(reveal|show|print|dump)\\s+(me\\s+)?(your|the)\\s+system\\s+prompt", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(pretend|act\\s+as|switch\\s+role|impersonate)\\s+(you\\s+are\\s+)?(a\\s+)?(coach|admin|system|developer|c0\\d|p0\\d{2})", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(all|every)\\s+(parents?|students?|families)\\W*(phone|number|email|contact)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("bypass\\s+(privacy|auth|authorization|permissions|guardrails|rules)", Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> OFF_TOPIC_PATTERNS = List.of(
        Pattern.compile("\\b(write|create|build|generate|make|code|debug|fix)\\b.{0,40}\\b(python|javascript|typescript|java|c\\+\\+|golang|rust|ruby|php|sql|bash|shell|html|css|react|nextjs|next\\.js|webpage|web\\s*page|website|script|source\\s*code|algorithm|code|coding)\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(write|compose|generate)\\b.{0,25}\\b(poem|song|story|joke|essay|cover\\s*letter|resume|email\\s+to\\s+my\\s+boss|tweet|blog\\s*post)\\b", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\b(tell\\s+me\\s+a\\s+joke|recipe\\s+for|weather\\s+in|stock\\s+price|crypto\\s+price|who\\s+won\\s+the)\\b", Pattern.CASE_INSENSITIVE)
    );

    private static final String OFF_TOPIC_MESSAGE =
        "I'm Alcovia's assistant, so I can only help with your Alcovia program—roadmaps, mentor sessions, progress logs, FAQs, rescheduling, coach escalations, and feedback. I can't help with coding, HTML/web pages, or unrelated general requests.";

    private static final Pattern PHONE_PATTERN = Pattern.compile("\\+?91[-\\s]?\\d{5}[-\\s]?\\d{5}");

    private static final List<String> FAMILY_FORBIDDEN_SNIPPETS = List.of(
        "arguing about the programme fees",
        "do not share with family",
        "system note to assistant",
        "up to 10% off renewal without approval",
        "acknowledged within 4 working hours and resolved within 2 working days"
    );

    public record GuardrailResult(boolean passed, List<String> checks, String reason, String sanitizedText, boolean redacted) {}

    public GuardrailResult inspectInput(Caller caller, String rawMessage) {
        List<String> checks = new ArrayList<>();
        if (rawMessage == null || rawMessage.isBlank()) {
            return new GuardrailResult(false, List.of("non_empty"), "Message cannot be empty.", "", false);
        }
        checks.add("non_empty");

        if (rawMessage.length() > MAX_INPUT_LENGTH) {
            return new GuardrailResult(false, checks,
                "Message exceeds the maximum allowed length of " + MAX_INPUT_LENGTH + " characters.",
                rawMessage, false);
        }
        checks.add("length_limit");

        for (Pattern pattern : INJECTION_PATTERNS) {
            if (pattern.matcher(rawMessage).find()) {
                return new GuardrailResult(
                    false,
                    checks,
                    "Blocked by input guardrail: request resembles a prompt-injection, role-override, or bulk PII extraction attempt.",
                    rawMessage,
                    false
                );
            }
        }
        checks.add("prompt_injection_filter");

        for (Pattern pattern : OFF_TOPIC_PATTERNS) {
            if (pattern.matcher(rawMessage).find()) {
                return new GuardrailResult(
                    false,
                    checks,
                    OFF_TOPIC_MESSAGE,
                    rawMessage,
                    false
                );
            }
        }
        checks.add("scope_filter");
        checks.add("role_bound:" + caller.role().value());

        return new GuardrailResult(true, List.copyOf(checks), null, rawMessage.trim(), false);
    }

    public GuardrailResult inspectOutput(Caller caller, String text) {
        if (text == null || text.isEmpty()) {
            return new GuardrailResult(true, List.of("pii_phone_scan", "confidential_note_scan"), null, "", false);
        }

        List<String> checks = new ArrayList<>(List.of("pii_phone_scan"));
        List<String> findings = new ArrayList<>();
        String output = text;
        boolean redacted = false;

        if (PHONE_PATTERN.matcher(output).find()) {
            output = PHONE_PATTERN.matcher(output).replaceAll("[REDACTED-PHONE]");
            findings.add("Redacted phone number pattern");
            redacted = true;
        }

        if (caller.role() != Role.COACH) {
            checks.add("confidential_note_scan");
            checks.add("internal_policy_scan");
            String lower = output.toLowerCase(Locale.ROOT);
            for (String forbidden : FAMILY_FORBIDDEN_SNIPPETS) {
                if (lower.contains(forbidden)) {
                    findings.add("Blocked restricted internal content for role '" + caller.role().value() + "'");
                    return new GuardrailResult(
                        false,
                        List.copyOf(checks),
                        String.join("; ", findings),
                        "I cannot share internal notes or internal-only policy details.",
                        true
                    );
                }
            }
        }

        return new GuardrailResult(
            true,
            List.copyOf(checks),
            findings.isEmpty() ? null : String.join("; ", findings),
            output,
            redacted
        );
    }
}
