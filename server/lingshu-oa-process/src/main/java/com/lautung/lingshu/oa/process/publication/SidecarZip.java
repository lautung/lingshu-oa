package com.lautung.lingshu.oa.process.publication;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** sidecar zip 合成唯一实现（review #587）：固定条目时间戳、同名 sidecar 条目被替换。 */
final class SidecarZip {

    private static final long FIXED_ENTRY_TIME =
            java.sql.Timestamp.valueOf("2026-01-01 00:00:00").getTime();

    private SidecarZip() {
    }

    static byte[] synthesize(byte[] originalZip, String sidecarEntry, byte[] sidecarJson)
            throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipInputStream source = new ZipInputStream(
                new ByteArrayInputStream(originalZip), StandardCharsets.UTF_8);
             ZipOutputStream target = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = source.getNextEntry()) != null) {
                if (sidecarEntry.equals(entry.getName())) {
                    continue;
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(FIXED_ENTRY_TIME);
                target.putNextEntry(copy);
                source.transferTo(target);
                target.closeEntry();
            }
            ZipEntry sidecar = new ZipEntry(sidecarEntry);
            sidecar.setTime(FIXED_ENTRY_TIME);
            target.putNextEntry(sidecar);
            target.write(sidecarJson);
            target.closeEntry();
        }
        return bytes.toByteArray();
    }
}
