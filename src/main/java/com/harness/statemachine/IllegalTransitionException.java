package com.harness.statemachine;

public class IllegalTransitionException extends RuntimeException {
    public IllegalTransitionException(TaskState from, TaskState to) {
        super("非法状态流转: " + from + " -> " + to);
    }
}
