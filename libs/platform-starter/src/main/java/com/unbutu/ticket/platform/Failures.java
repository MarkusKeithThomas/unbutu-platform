package com.unbutu.ticket.platform;

/** Rút gọn exception thành 1 dòng cho log: nguyên nhân gốc mới nói đúng chỗ gãy (vd. ConnectException, SQLTransientConnectionException). */
final class Failures {

    private Failures() {
    }

    static String describe(Throwable e) {
        Throwable root = e;
        for (int i = 0; i < 20 && root.getCause() != null; i++) {
            root = root.getCause();
        }
        String message = root.getMessage();
        if (message == null) {
            return root.getClass().getSimpleName();
        }
        return root.getClass().getSimpleName() + ": " + (message.length() > 300 ? message.substring(0, 300) + "…" : message);
    }
}
