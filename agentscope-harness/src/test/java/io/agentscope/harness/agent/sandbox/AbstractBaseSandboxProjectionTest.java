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
package io.agentscope.harness.agent.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.sandbox.layout.WorkspaceProjectionEntry;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AbstractBaseSandboxProjectionTest {

    private static final String MARKER = ".agentscope/workspace-projection.sha256";

    @TempDir Path tempDir;

    @Test
    void startRehydratesWhenProjectionHashMatchesButRemoteMarkerIsMissing() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve(".skills-cache/vip_database/order_query1/scripts"));
        Files.writeString(
                source.resolve(
                        ".skills-cache/vip_database/order_query1/scripts/query_orders_ob.py"),
                "print('ok')");
        WorkspaceSpec spec = projectionSpec(source, tempDir.resolve("remote"));
        WorkspaceProjectionApplier.ProjectionPayload payload =
                WorkspaceProjectionApplier.build(spec);
        TestSandboxState state = newState(spec);
        state.setWorkspaceRootReady(true);
        state.setWorkspaceProjectionHash(payload.hash());
        Files.createDirectories(Path.of(spec.getRoot()));
        TestSandbox sandbox = new TestSandbox(state);

        sandbox.start();

        assertEquals(1, sandbox.hydrateCount);
        assertTrue(
                Files.exists(
                        Path.of(spec.getRoot())
                                .resolve(
                                        ".skills-cache/vip_database/order_query1/scripts/query_orders_ob.py")));
        assertEquals(
                payload.hash(), Files.readString(Path.of(spec.getRoot()).resolve(MARKER)).trim());
        assertEquals(payload.hash(), state.getWorkspaceProjectionHash());
    }

    @Test
    void startSkipsRehydrateWhenHashMarkerAndProbePathsMatch() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve(".skills-cache/ns/skill/scripts"));
        Files.writeString(source.resolve(".skills-cache/ns/skill/scripts/run.py"), "print('ok')");
        WorkspaceSpec spec = projectionSpec(source, tempDir.resolve("remote"));
        WorkspaceProjectionApplier.ProjectionPayload payload =
                WorkspaceProjectionApplier.build(spec);
        TestSandboxState state = newState(spec);
        state.setWorkspaceRootReady(true);
        state.setWorkspaceProjectionHash(payload.hash());
        Path remote = Path.of(spec.getRoot());
        Files.createDirectories(remote.resolve(".skills-cache/ns/skill/scripts"));
        Files.createDirectories(remote.resolve(".agentscope"));
        Files.writeString(remote.resolve(MARKER), payload.hash() + "\n");
        TestSandbox sandbox = new TestSandbox(state);

        sandbox.start();

        assertEquals(0, sandbox.hydrateCount);
        assertEquals(payload.hash(), state.getWorkspaceProjectionHash());
    }

    @Test
    void buildRecordsProbePathsForProjectedTopLevelEntries() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve(".skills-cache/ns/skill"));
        Files.createDirectories(source.resolve("skills/local"));
        Files.writeString(source.resolve("AGENTS.md"), "agent");
        Files.writeString(source.resolve(".skills-cache/ns/skill/SKILL.md"), "cached");
        Files.writeString(source.resolve("skills/local/SKILL.md"), "local");

        WorkspaceProjectionEntry projection = new WorkspaceProjectionEntry();
        projection.setSourceRoot(source.toString());
        projection.setIncludeRoots(List.of("AGENTS.md", ".skills-cache", "skills"));
        WorkspaceSpec spec = new WorkspaceSpec();
        spec.getEntries().put("__workspace_projection__", projection);

        WorkspaceProjectionApplier.ProjectionPayload payload =
                WorkspaceProjectionApplier.build(spec);

        assertEquals(List.of(".skills-cache", "AGENTS.md", "skills"), payload.probePaths());
    }

    private static WorkspaceSpec projectionSpec(Path source, Path remote) {
        WorkspaceProjectionEntry projection = new WorkspaceProjectionEntry();
        projection.setSourceRoot(source.toString());
        projection.setIncludeRoots(List.of(".skills-cache"));
        WorkspaceSpec spec = new WorkspaceSpec();
        spec.setRoot(remote.toString());
        spec.getEntries().put("__workspace_projection__", projection);
        return spec;
    }

    private static TestSandboxState newState(WorkspaceSpec spec) {
        TestSandboxState state = new TestSandboxState();
        state.setSessionId("state-1");
        state.setWorkspaceSpec(spec);
        return state;
    }

    private static final class TestSandboxState extends SandboxState {}

    private static final class TestSandbox extends AbstractBaseSandbox {

        private final TestSandboxState state;
        private int hydrateCount;

        TestSandbox(TestSandboxState state) {
            super(state);
            this.state = state;
        }

        @Override
        protected ExecResult doExec(
                RuntimeContext runtimeContext, String command, int timeoutSeconds)
                throws Exception {
            Process process = new ProcessBuilder("sh", "-c", command).start();
            boolean done = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!done) {
                process.destroyForcibly();
                throw new SandboxException.ExecTimeoutException(command, timeoutSeconds);
            }
            String stdout = new String(process.getInputStream().readAllBytes());
            String stderr = new String(process.getErrorStream().readAllBytes());
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                throw new SandboxException.ExecException(exitCode, stdout, stderr);
            }
            return new ExecResult(exitCode, stdout, stderr, false);
        }

        @Override
        protected InputStream doPersistWorkspace() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        protected void doHydrateWorkspace(InputStream archive) throws Exception {
            hydrateCount++;
            Files.createDirectories(Path.of(getWorkspaceRoot()));
            WorkspaceArchiveExtractor.extractTarArchive(Path.of(getWorkspaceRoot()), archive);
        }

        @Override
        protected void doSetupWorkspace() throws Exception {
            Files.createDirectories(Path.of(getWorkspaceRoot()));
        }

        @Override
        protected void doDestroyWorkspace() {}

        @Override
        protected String getWorkspaceRoot() {
            return state.getWorkspaceSpec().getRoot();
        }
    }
}
