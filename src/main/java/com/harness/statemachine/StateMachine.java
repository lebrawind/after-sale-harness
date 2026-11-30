package com.harness.statemachine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class StateMachine {
    private static final Logger log = LoggerFactory.getLogger(StateMachine.class);

    public static void transit(TaskState from, TaskState to, long taskId, String operator) {
        TaskState.check(from, to);
        log.info("[状态流转] task={} {} -> {} (by {})", taskId, from, to, operator);
    }
}
