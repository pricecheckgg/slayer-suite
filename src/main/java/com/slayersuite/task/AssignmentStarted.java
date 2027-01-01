package com.slayersuite.task;

import lombok.Value;

/**
 * Posted once when a brand-new assignment begins (not on login into a task already underway).
 * When the task's name changed too, this comes after the TaskChanged that names it.
 */
@Value
public class AssignmentStarted
{
	String name;
	int amount;
}
