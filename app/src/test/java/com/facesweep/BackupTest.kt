package com.facesweep

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupTest {
    @Test fun copyLimitRejectsUnboundedInput() {
        val bytes = "face-sweep".encodeToByteArray()
        val output = ByteArrayOutputStream()
        bytes.inputStream().copyToLimit(output, bytes.size.toLong())
        assertArrayEquals(bytes, output.toByteArray())
        assertThrows(IOException::class.java) {
            bytes.inputStream().copyToLimit(ByteArrayOutputStream(), 3)
        }
    }

    @Test fun backupKeyDependsOnPasswordAndSalt() {
        val password = "test-only backup words".toCharArray()
        val salt = ByteArray(24)
        val key = backupKey(password, salt)
        assertArrayEquals(key, backupKey(password, salt))
        assertFalse(key.contentEquals(backupKey(password, ByteArray(24) { 1 })))
        assertFalse(key.contentEquals(backupKey("other test password".toCharArray(), salt)))
    }
}
