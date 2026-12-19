package me.rerere.rikkahub.data.runtime

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import me.rerere.workspace.ssh.*
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.command.AbstractCommandSupport
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider

/** Loopback only. The server starts the fixture regardless of what is on the host PATH. */
fun main(args: Array<String>) {
    val server = SshServer.setUpDefaultServer().apply {
        host = "127.0.0.1"
        port = 0
        keyPairProvider = SimpleGeneratorHostKeyProvider()
        passwordAuthenticator = PasswordAuthenticator { user, password, _ ->
            user == "test" && password == "synthetic"
        }
        commandFactory = CommandFactory { _, name ->
            check(name == "infoset-sol-bridge")
            object : AbstractCommandSupport(name, null) {
                override fun run() {
                    val fixture = ProcessBuilder(args.single(), "-B", "-u", "fixture.py")
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
                    try {
                        thread(isDaemon = true) {
                            if (!fixture.waitFor(20, TimeUnit.SECONDS)) fixture.destroyForcibly()
                        }
                        thread(isDaemon = true) {
                            try {
                                fixture.outputStream.use { stdin ->
                                    inputStream.bufferedReader().forEachLine {
                                        stdin.write((it + "\n").toByteArray())
                                        stdin.flush()
                                    }
                                }
                            } catch (_: IOException) {
                                // The channel can close immediately after the final frame.
                            }
                        }
                        fixture.inputStream.bufferedReader().forEachLine {
                            outputStream.write((it + "\n").toByteArray())
                            outputStream.flush()
                        }
                        onExit(fixture.waitFor())
                    } finally {
                        fixture.destroyForcibly()
                    }
                }
            }
        }
        start()
    }
    try {
        val destination = SshConnectionConfig("127.0.0.1", server.port, "test", SshAuthType.PASSWORD,
            password = "synthetic", remoteDir = "/unused")
        val hostKey = try {
            SshConnection.open(destination).use { error("Unexpected unpinned connection") }
        } catch (unknown: SshUnknownHostKeyException) {
            unknown.hostKey
        }
        SolBridgeLink.open(destination.copy(hostKey = hostKey)).use { link ->
            checkSolContract(link::write, link::read)
        }
        println("PASS Kotlin <-> pinned SSH loopback <-> Python fixture")
    } finally {
        server.stop(true)
    }
}
