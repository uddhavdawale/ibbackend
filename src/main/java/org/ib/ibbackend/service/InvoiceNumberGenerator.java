package org.ib.ibbackend.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.security.SecureRandom;

public final class InvoiceNumberGenerator {
    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyMMddHHmmss");
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyMMdd");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();

    private InvoiceNumberGenerator() {
    }

    public static String generate() {
        String timestamp = LocalDateTime.now().format(TIMESTAMP_FORMAT);
        String randomSuffix = String.format(java.util.Locale.ROOT, "%04d", RANDOM.nextInt(10_000));
        return "INV-" + timestamp + "-" + randomSuffix;
    }

    public static String generateGstr1Compatible() {
        StringBuilder randomSuffix = new StringBuilder(7);
        for (int index = 0; index < 7; index++) {
            randomSuffix.append(BASE36[RANDOM.nextInt(BASE36.length)]);
        }
        return "INV" + LocalDateTime.now().format(DATE_FORMAT) + randomSuffix;
    }
}
