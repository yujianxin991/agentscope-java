/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.agentscope.harness.agent.filesystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.agentscope.harness.agent.filesystem.local.LocalFilesystemWithShell;
import io.agentscope.harness.agent.filesystem.model.ExecuteResponse;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Regression tests for {@link LocalFilesystemWithShell#execute} pipe draining.
 */
class LocalFilesystemWithShellExecuteTest {

    private static final int PIPE_FILL_BYTES = 512 * 1024;

    @TempDir Path tempDir;

    @Test
    void executeLargeStdoutCompletesWithoutFalseTimeout() {
        LocalFilesystemWithShell fs =
                new LocalFilesystemWithShell(tempDir, false, 10, 200_000, null, false);

        ExecuteResponse response =
                fs.execute(
                        null,
                        pythonCommand(
                                "import sys; sys.stdout.write('x' * "
                                        + PIPE_FILL_BYTES
                                        + "); sys.stdout.flush()"),
                        10);

        assertEquals(
                0,
                response.exitCode(),
                "Large stdout should not deadlock on the OS pipe buffer (would report exit code"
                        + " 124)");
        assertFalse(
                response.output().contains("Command timed out"),
                "Fast commands with large output must not be reported as timed out");
    }

    @Test
    void executeStillTimesOutRealLongRunningCommand() {
        LocalFilesystemWithShell fs = new LocalFilesystemWithShell(tempDir.toString());

        ExecuteResponse response = fs.execute(null, pythonCommand("import time; time.sleep(3)"), 1);

        assertEquals(124, response.exitCode());
        assertTrue(response.output().contains("Command timed out after 1 seconds"));
    }

    private static String pythonCommand(String code) {
        String python = System.getProperty("python.executable", "python3");
        assumePythonAvailable(python);
        return python + " -c " + shellQuote(code);
    }

    private static void assumePythonAvailable(String python) {
        try {
            Process proc = new ProcessBuilder(python, "--version").start();
            boolean finished = proc.waitFor(2, TimeUnit.SECONDS);
            assumeTrue(
                    finished && proc.exitValue() == 0,
                    python + " is required for shell execution tests");
        } catch (Exception e) {
            assumeTrue(false, python + " is required for shell execution tests: " + e.getMessage());
        }
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }
}
