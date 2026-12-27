package org.jetbrains.kotlin.formver.testrunner;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A lease for one server run. Call awaitReady before doing work and close after cleanup. */
final class BuildSlot implements Closeable {
    private final String helper;
    private final Process process;
    private volatile boolean releasing;

    BuildSlot(String helper) throws IOException {
        this.helper = helper;
        process = new ProcessBuilder(helper, "lease").redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    void awaitReady() throws IOException {
        for (byte expected : "READY\n".getBytes(StandardCharsets.US_ASCII)) {
            int actual = process.getInputStream().read();
            if (actual != expected) {
                throw new IOException(helper + " lease: expected byte " + expected + ", got " + actual);
            }
        }
        process.onExit().thenRun(() -> {
            if (!releasing) {
                try {
                    System.err.println(helper + " lease exited during a run with status " + process.exitValue());
                    ProcessHandle.current().descendants().forEach(ProcessHandle::destroyForcibly);
                } finally {
                    Runtime.getRuntime().halt(2);
                }
            }
        });
    }

    @Override
    public void close() throws IOException {
        releasing = true;
        boolean early = !process.isAlive();
        try (var stdout = process.getInputStream()) {
            process.getOutputStream().close();
        } finally {
            process.onExit().join();
        }
        if (early || process.exitValue() != 0) {
            throw new IOException(helper + " lease exited " + (early ? "before" : "on") +
                " release with status " + process.exitValue());
        }
    }
}
