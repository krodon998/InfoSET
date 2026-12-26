package me.rerere.workspace.ssh

import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.command.AbstractCommandSupport
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

class SshSolBridgeTest {
    @get:Rule val directory = TemporaryFolder()

    @Test(timeout = 30000)
    fun requiresTrustedHostAndUsesOnlyFixedNonTerminalChannel() {
        val commands = CopyOnWriteArrayList<String>()
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(directory.root.toPath().resolve("test-key"))
            passwordAuthenticator = PasswordAuthenticator { u, p, _ -> u == "test" && p == "fixture" }
            commandFactory = CommandFactory { _, name ->
                commands.add(name)
                object : AbstractCommandSupport(name, null) {
                    override fun run() {
                        errorStream.write("diagnostic".toByteArray())
                        errorStream.flush()
                        repeat(2) {
                            val bytes = inputStream.readNBytes(9)
                            outputStream.write(bytes)
                            outputStream.flush()
                        }
                        onExit(0)
                    }
                }
            }
            start()
        }
        try {
            val target = SshConnectionConfig("127.0.0.1", server.port, "test", SshAuthType.PASSWORD,
                password = "fixture", remoteDir = "/unrelated")
            assertThrows(IllegalArgumentException::class.java) { SshSolBridge.open(target) }
            val key = assertThrows(SshUnknownHostKeyException::class.java) { SshConnection.open(target) }.hostKey
            assertThrows(SshHostKeyChangedException::class.java) {
                SshSolBridge.open(target.copy(hostKey = key.copy(key = "AQID")))
            }
            assertEquals(0, commands.size)
            SshSolBridge.open(target.copy(hostKey = key)).use { bridge ->
                for (line in listOf("  中文\n", "  回传\n")) {
                    bridge.output.write(line.toByteArray())
                    bridge.output.flush()
                    assertEquals(line, bridge.input.readNBytes(9).decodeToString())
                }
            }
            assertEquals(listOf("infoset-sol-bridge"), commands.toList())
        } finally {
            server.stop(true)
        }
    }
}
