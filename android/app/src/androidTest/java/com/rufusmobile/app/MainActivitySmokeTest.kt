package com.rufusmobile.app

import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke test: activity launches without crashing.
 * Does NOT touch USB devices or write to storage.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class MainActivitySmokeTest {
    @get:Rule
    val rule = ActivityScenarioRule(MainActivity::class.java)

    @Test
    fun activityLaunches() {
        // If onCreate crashes, this test fails.
        rule.scenario.onActivity { /* launched */ }
    }
}
