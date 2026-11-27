package com.aicompanion.client;

import com.aicompanion.network.CompanionPayloads;

import java.util.ArrayList;
import java.util.List;

public class ClientCompanionState {
    public static List<CompanionPayloads.CompanionSummary> companions = new ArrayList<>();
    public static String ollamaUrl = "http://127.0.0.1:11434";
    public static String modelName = "qwen2.5:7b";
    public static String testStatus = "";
}
