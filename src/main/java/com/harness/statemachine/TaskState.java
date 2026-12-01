package com.harness.statemachine;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum TaskState {
    RECEIVED, COLLECTING, DECIDING,
    PENDING_APPROVAL, EXECUTING,
    DONE, REJECTED, MANUAL;

    private static final Map<TaskState, Set<TaskState>> ALLOWED = Map.of(
            RECEIVED,         EnumSet.of(COLLECTING),
            COLLECTING,       EnumSet.of(DECIDING, MANUAL),
            DECIDING,         EnumSet.of(PENDING_APPROVAL, EXECUTING, REJECTED),
            PENDING_APPROVAL, EnumSet.of(EXECUTING, REJECTED, MANUAL),   // MANUAL: 客服驳回建议 → 转线下人工
            EXECUTING,        EnumSet.of(DONE, MANUAL),
            DONE,             EnumSet.noneOf(TaskState.class),   // 终态：不可流转
            REJECTED,         EnumSet.noneOf(TaskState.class),
            MANUAL,           EnumSet.noneOf(TaskState.class)
    );

    public static void check(TaskState from, TaskState to) {
        if (!ALLOWED.get(from).contains(to)) {
            throw new IllegalTransitionException(from, to);
        }
    }
}
