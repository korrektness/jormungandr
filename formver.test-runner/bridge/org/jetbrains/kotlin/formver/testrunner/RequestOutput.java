package org.jetbrains.kotlin.formver.testrunner;

/** Reads an output destination supplied to the current runner request or to a standalone test JVM. */
public final class RequestOutput {
    private RequestOutput() {}

    public static String directory(String environmentVariable) {
        return System.getProperty("formver.testRunner.output." + environmentVariable, System.getenv(environmentVariable));
    }
}
