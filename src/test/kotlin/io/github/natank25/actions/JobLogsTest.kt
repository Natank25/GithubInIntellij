package io.github.natank25.actions

import org.junit.Assert.assertEquals
import org.junit.Test

class JobLogsTest {
    @Test
    fun `timestamps, colour codes and markers out`() {
        val log = "﻿2026-12-17T09:00:10.1234567Z ##[group]Run tests\r\n" +
            "2026-12-17T09:00:11.0000000Z \u001B[32mok\u001B[0m 12 tests\r\n" +
            "2026-12-17T09:00:12.0000000Z ##[endgroup]\n" +
            "2026-12-17T09:00:13.0000000Z ##[error]Process completed with exit code 1.\n" +
            "2026-12-17T09:00:14.0000000Z ##[debug]details"
        assertEquals("▸ Run tests\nok 12 tests\n\nError: Process completed with exit code 1.\ndetails", JobLogs.clean(log))
    }

    @Test
    fun `timestamps can be kept`() {
        assertEquals("2026-12-17T09:00:11Z ok", JobLogs.clean("2026-12-17T09:00:11Z ok", timestamps = true))
    }
}
