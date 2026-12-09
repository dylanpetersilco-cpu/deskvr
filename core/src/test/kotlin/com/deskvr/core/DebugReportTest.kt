package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.diag.CheckResult
import com.deskvr.core.diag.CheckStatus
import com.deskvr.core.diag.DebugReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugReportTest {
    @Test fun tokenIsMaskedInSettings() {
        val s = DeskVrSettings(pcHost = "192.168.1.20", pcToken = "SuperSecret123")
        val text = DebugReport.maskSettings(s.toString())
        assertFalse(text.contains("SuperSecret123"))
        assertTrue(text.contains("pcToken=Su**********23"))
        assertTrue(text.contains("pcHost=192.168.1.20"))
    }

    @Test fun summaryCountsProblems() {
        val ok = listOf(CheckResult("a", CheckStatus.PASS, "fine"))
        assertEquals("Everything looks ready", DebugReport.summary(ok))
        val bad = ok + CheckResult("b", CheckStatus.FAIL, "no", "do x") + CheckResult("c", CheckStatus.WARN, "hm")
        assertEquals("1 problem(s) to fix, 1 warning(s)", DebugReport.summary(bad))
    }

    @Test fun reportHasChecksFixesAndSections() {
        val r = DebugReport.build("0.2.0 (2)", "samsung SM-S911B", listOf(CheckResult("Camera", CheckStatus.FAIL, "denied", "Allow camera")),
            "DeskVrSettings(pcToken=abcdefgh)", mapOf("Log" to "line1\nline2\n"))
        assertTrue(r.contains("[FAIL] Camera: denied"))
        assertTrue(r.contains("fix: Allow camera"))
        assertTrue(r.contains("== Log ==\nline1\nline2"))
        assertFalse(r.contains("abcdefgh"))
    }
}
