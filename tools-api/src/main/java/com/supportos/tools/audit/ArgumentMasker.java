package com.supportos.tools.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

/** Serialises arguments for the audit log with secrets masked and long text cut. */
@Component
public class ArgumentMasker {

    private static final Pattern SENSITIVE =
            Pattern.compile("(?i).*(password|secret|token|card|cvv|account|iban|upi|otp).*");
    private static final int MAX_TEXT = 300;

    private final ObjectMapper mapper;

    public ArgumentMasker(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String mask(Map<String, String> pathVariables, Object body) {
        ObjectNode root = mapper.createObjectNode();
        root.set("path", mapper.valueToTree(pathVariables));
        if (body != null) {
            root.set("body", clean(mapper.valueToTree(body)));
        }
        return root.toString();
    }

    private JsonNode clean(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.properties().forEach(e -> {
                if (SENSITIVE.matcher(e.getKey()).matches()) {
                    e.setValue(TextNode.valueOf("***"));
                } else {
                    e.setValue(clean(e.getValue()));
                }
            });
            return object;
        }
        if (node.isTextual() && node.asText().length() > MAX_TEXT) {
            return TextNode.valueOf(node.asText().substring(0, MAX_TEXT) + "...");
        }
        return node;
    }
}
