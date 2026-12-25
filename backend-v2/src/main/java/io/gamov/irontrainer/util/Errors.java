package io.gamov.irontrainer.util;

public final class Errors {

    private static final int MAX = 300;

    private Errors() {}

    /** The innermost cause on one short line. Outer AI exceptions quote the whole
     * reply, which holds the athlete's data and does not belong in the log. */
    public static String rootCause(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        String s = t.toString().replaceAll("\\s+", " ");
        return s.length() <= MAX ? s : s.substring(0, MAX) + "...";
    }
}
