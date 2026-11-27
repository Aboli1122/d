package com.aicompanion.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Structured response returned by local Ollama model:
 * a natural Persian/English chat reply + 0..N concrete gameplay actions.
 */
public class AiAction {
    public String reply = "";
    public List<ToolStep> actions = new ArrayList<>();

    public static class ToolStep {
        public String tool = "idle";
        public String target = "";
        public int count = 1;
        public String note = "";
    }
}
