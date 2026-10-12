package net.metatraderapi.stream;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One frame from the stream, {@code {"type": "...", "data": ...}}. {@code snapshot} is true on the
 * POSITIONS / ORDERS frames sent right after every (re)connect. {@code raw} is the whole frame
 * (for a non-JSON frame: a text node, with {@code type == null}).
 */
public record StreamFrame(String type, JsonNode data, boolean snapshot, JsonNode raw) {
}
