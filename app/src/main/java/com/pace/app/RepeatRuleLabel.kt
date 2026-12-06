package com.pace.app

import com.pace.app.domain.RepeatFrequency
import com.pace.app.domain.RepeatRule

internal fun RepeatRule.displayLabel(): String = when (frequency) {
    RepeatFrequency.Daily -> "每天"
    RepeatFrequency.Weekly -> weekdays.sorted().joinToString("、") { "周${"一二三四五六日"[it.ordinal]}" }
    RepeatFrequency.DateRange -> "$start 至 $end，每天一次"
}
