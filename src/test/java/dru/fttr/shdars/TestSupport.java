package dru.fttr.shdars;

public final class TestSupport {
    private TestSupport() {}

    public static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    public static void near(double expected, double actual, double tolerance, String message) {
        if (!Double.isFinite(actual) || Math.abs(expected - actual) > tolerance) {
            throw new AssertionError(message + " | expected=" + expected + ", actual=" + actual + ", tol=" + tolerance);
        }
    }
}
