// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Read or append a firmware download's chunk list. */
final class FirmwareChunkLog {
    static String[] records(File list) throws IOException {
        // The setup guide reads this small file repeatedly. Read it without a fixed 64 KiB
        // scratch buffer or the extra copy made by ByteArrayOutputStream.toByteArray().
        String text = new String(Files.readAllBytes(list.toPath()), StandardCharsets.US_ASCII);
        // Only newline-terminated records count: a torn "1" might be the start of "12".
        int end = text.lastIndexOf('\n');
        return end < 0 ? new String[0] : text.substring(0, end + 1).split("\n");
    }

    static FileOutputStream append(File list) throws IOException {
        // records ignores an unfinished line. Discard it before the workers start:
        // a torn "1" followed by "2\n" would otherwise mark chunk 12 complete.
        try (RandomAccessFile log = new RandomAccessFile(list, "rw")) {
            long end = log.length();
            while (end > 0) {
                log.seek(end - 1);
                if (log.read() == '\n') break;
                end--;
            }
            if (end != log.length()) {
                log.setLength(end);
                log.getFD().sync();
            }
        }
        return new FileOutputStream(list, true);
    }
}
