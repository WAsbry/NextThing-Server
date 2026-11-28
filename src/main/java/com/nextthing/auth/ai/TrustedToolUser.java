package com.nextthing.auth.ai;

import com.google.adk.tools.ToolContext;

final class TrustedToolUser {

    private TrustedToolUser() {
    }

    static long requireUserId(ToolContext toolContext) {
        if (toolContext == null || toolContext.userId() == null || toolContext.userId().isBlank()) {
            throw new IllegalStateException("Missing authenticated user in tool context");
        }

        try {
            long userId = Long.parseLong(toolContext.userId());
            if (userId <= 0) {
                throw new IllegalStateException("Invalid authenticated user in tool context");
            }
            return userId;
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid authenticated user in tool context", e);
        }
    }
}
