package io.llmmatrix.platform.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import io.llmmatrix.platform.api.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BaseSelection {
    private BaseSelection() {}

    static List<UUID> parse(JsonNode value) {
        if (value == null) return null;
        if (!value.isArray()) throw invalid();
        var ids = new ArrayList<UUID>(value.size());
        for (JsonNode item : value) {
            String text = item.textValue();
            if (text == null || text.length() != 36) throw invalid();
            try {
                UUID id = UUID.fromString(text);
                if (!id.toString().equalsIgnoreCase(text)) throw invalid();
                ids.add(id);
            } catch (IllegalArgumentException ex) {
                throw invalid();
            }
        }
        return ids;
    }

    private static ApiException invalid() {
        return new ApiException(400, "INVALID_REQUEST", "baseIds 须为知识库 ID 数组");
    }
}
