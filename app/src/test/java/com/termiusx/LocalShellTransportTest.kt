package com.termiusx

import com.termiusx.ssh.CrLfNormalizingInputStream
import com.termiusx.ssh.LocalEchoLineDisciplineOutputStream
import com.termiusx.ssh.LocalShellTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

class LocalShellTransportTest {

    @Test
    fun localEcho_echoesTypedChars_handlesEnterAndBackspace() {
        val forwarded = ByteArrayOutputStream()
        val echoed = ByteArrayOutputStream()
        val out = LocalEchoLineDisciplineOutputStream(forwarded) { echoed.write(it) }

        out.write("lsx".toByteArray(Charsets.UTF_8))
        out.write(0x7F) // DEL backspace removes 'x'
        out.write("\r".toByteArray(Charsets.UTF_8))

        assertEquals("lsx\u0008 \u0008\r\n", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("ls\n", forwarded.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun localEcho_handlesCrLfWithoutDoubleNewline() {
        val forwarded = ByteArrayOutputStream()
        val echoed = ByteArrayOutputStream()
        val out = LocalEchoLineDisciplineOutputStream(forwarded) { echoed.write(it) }

        out.write("pwd\r\n".toByteArray(Charsets.UTF_8))

        assertEquals("pwd\r\n", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("pwd\n", forwarded.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun localEcho_backspaceRemovesFullUtf8Character() {
        val forwarded = ByteArrayOutputStream()
        val echoed = ByteArrayOutputStream()
        val out = LocalEchoLineDisciplineOutputStream(forwarded) { echoed.write(it) }

        out.write("aé".toByteArray(Charsets.UTF_8))
        out.write(0x08) // BS removes 'é' (2 UTF-8 bytes)
        out.write("\n".toByteArray(Charsets.UTF_8))

        assertEquals("aé\u0008 \u0008\r\n", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("a\n", forwarded.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun localEcho_handlesCtrlC_ctrlU_ctrlL_andIgnoresArrowEscapeSequences() {
        val forwarded = ByteArrayOutputStream()
        val echoed = ByteArrayOutputStream()
        val out = LocalEchoLineDisciplineOutputStream(forwarded) { echoed.write(it) }

        out.write("ab\u001B[Ac\u0003".toByteArray(Charsets.UTF_8))
        assertEquals("abc^C\r\n", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("\n", forwarded.toString(Charsets.UTF_8.name()))

        echoed.reset()
        forwarded.reset()
        out.write("xyz\u0015ok\r".toByteArray(Charsets.UTF_8))
        assertEquals("xyz\u0008 \u0008\u0008 \u0008\u0008 \u0008ok\r\n", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("ok\n", forwarded.toString(Charsets.UTF_8.name()))

        echoed.reset()
        forwarded.reset()
        out.write("\u000C".toByteArray(Charsets.UTF_8))
        assertEquals("\u001B[2J\u001B[H", echoed.toString(Charsets.UTF_8.name()))
        assertEquals("\n", forwarded.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun crLfNormalizer_convertsBareLfAndPreservesExistingCrLf() {
        val input = "line1\nline2\r\nline3\n".toByteArray(Charsets.UTF_8)

        // Bulk read
        val bulkStream = CrLfNormalizingInputStream(ByteArrayInputStream(input))
        val bulkOut = ByteArrayOutputStream()
        val buf = ByteArray(4)
        while (true) {
            val n = bulkStream.read(buf)
            if (n <= 0) break
            bulkOut.write(buf, 0, n)
        }
        assertEquals("line1\r\nline2\r\nline3\r\n", bulkOut.toString(Charsets.UTF_8.name()))

        // Single-byte read
        val byteStream = CrLfNormalizingInputStream(ByteArrayInputStream(input))
        val byteOut = ByteArrayOutputStream()
        while (true) {
            val b = byteStream.read()
            if (b == -1) break
            byteOut.write(b)
        }
        assertEquals("line1\r\nline2\r\nline3\r\n", byteOut.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun localShellTransport_executesCommandAndEchoesVisibly() {
        val sh = File("/bin/sh")
        if (!sh.exists() || !sh.canExecute()) return

        val pb = ProcessBuilder(sh.absolutePath, "-i").redirectErrorStream(true)
        pb.environment()["PS1"] = "$ "
        val process = pb.start()
        val transport = LocalShellTransport(process)
        val echoed = ByteArrayOutputStream()
        transport.echoListener = { synchronized(echoed) { echoed.write(it) } }

        try {
            transport.outputStream.write("echo hello_local\r".toByteArray(Charsets.UTF_8))
            transport.outputStream.write("exit\r".toByteArray(Charsets.UTF_8))

            val output = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (true) {
                val n = transport.inputStream.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
            }
            process.waitFor(5, TimeUnit.SECONDS)

            val echoText = synchronized(echoed) { echoed.toString(Charsets.UTF_8.name()) }
            val outText = output.toString(Charsets.UTF_8.name())
            assertTrue("Expected echoed command, got: $echoText", echoText.contains("echo hello_local\r\n"))
            assertTrue("Expected CRLF output from shell, got: $outText", outText.contains("hello_local\r\n"))
        } finally {
            transport.close()
        }
    }
}
