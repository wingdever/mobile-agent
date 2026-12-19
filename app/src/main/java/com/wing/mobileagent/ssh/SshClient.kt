package com.wing.mobileagent.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchChangedHostKeyException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import com.wing.mobileagent.config.SshSettings
import com.wing.mobileagent.config.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import kotlin.coroutines.coroutineContext

/**
 * The one SSH host of [SshSettings]: commands over an exec channel, files over
 * SFTP. One session is kept open and reused; it is dropped when the settings
 * change or an operation fails, and opened again on the next call.
 *
 * One interactive shell (the SSH chat's terminal) can stay open on the same
 * session: it outlives the page, and its recent output is kept for replay.
 *
 * Host keys are trusted on first use: the first key seen is remembered, and a
 * different key later is refused until the user forgets the old one.
 */
class SshClient(val settings: SshSettings) {
    private val lock = Mutex()
    @Volatile private var session: Session? = null

    data class ExecResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean, val truncated: Boolean)

    data class Entry(val name: String, val isDirectory: Boolean, val size: Long, val modified: Long)

    /** Who and where, for approval prompts and results: user@host:port. */
    fun target(): String = settings.host.let { "${it.user}@${it.host}" + if (it.port == 22) "" else ":${it.port}" }

    fun disconnect() {
        session?.disconnect()
        session = null
    }

    /* ---------- persistent terminal ---------- */

    @Volatile private var shell: ChannelShell? = null
    @Volatile private var shellIn: OutputStream? = null
    private val scrollback = StringBuilder()

    /** Receives terminal output as it arrives, and null when the shell ends. */
    @Volatile var shellListener: ((String?) -> Unit)? = null

    val shellOpen: Boolean get() = shell?.isConnected == true

    /** Opens the shell if it is not open; returns the output kept so far, for the terminal to replay. */
    suspend fun shellAttach(cols: Int, rows: Int): String {
        if (!shellOpen) withSession { s ->
            val channel = s.openChannel("shell") as ChannelShell
            channel.setPtyType("xterm-256color", cols, rows, 0, 0)
            val input = channel.inputStream
            shellIn = channel.outputStream
            channel.connect(CONNECT_TIMEOUT_MS)
            synchronized(scrollback) { scrollback.setLength(0) }
            shell = channel
            Thread({
                val reader = InputStreamReader(input, Charsets.UTF_8)
                val buf = CharArray(4096)
                try {
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        val text = String(buf, 0, n)
                        synchronized(scrollback) {
                            scrollback.append(text)
                            if (scrollback.length > SCROLLBACK) scrollback.delete(0, scrollback.length - SCROLLBACK)
                        }
                        shellListener?.invoke(text)
                    }
                } catch (_: Exception) {
                } finally {
                    if (shell === channel) { shell = null; shellIn = null }
                    shellListener?.invoke(null)
                }
            }, "ssh-shell").apply { isDaemon = true }.start()
        }
        shell?.setPtySize(cols, rows, 0, 0)
        return synchronized(scrollback) { scrollback.toString() }
    }

    /** Keystrokes from the terminal (already encoded by it: Enter is \r, Ctrl-C is \u0003). */
    fun shellWrite(data: String) {
        val out = shellIn ?: return
        runCatching { out.write(data.toByteArray(Charsets.UTF_8)); out.flush() }
    }

    fun shellResize(cols: Int, rows: Int) {
        shell?.takeIf { it.isConnected }?.setPtySize(cols, rows, 0, 0)
    }

    fun shellClose() {
        shell?.disconnect()
        shell = null
        shellIn = null
    }

    /** Uses an existing private key (OpenSSH or PEM, no passphrase) instead of the generated one; returns its public line. */
    fun importKey(text: String): String {
        val bytes = (text.trim() + "\n").toByteArray()
        val pair = try {
            KeyPair.load(JSch(), bytes, null)
        } catch (e: Exception) {
            throw IllegalArgumentException(tr("读不出这把私钥：${e.message}", "Cannot read this private key: ${e.message}"))
        }
        require(!pair.isEncrypted) { tr("暂不支持带口令的私钥", "Keys with a passphrase are not supported yet") }
        val pub = ByteArrayOutputStream().also { pair.writePublicKey(it, "mobile-agent") }.toString().trim()
        pair.dispose()
        settings.saveKeyPair(bytes, pub)
        disconnect()
        return pub
    }

    /** The remembered host key's SHA256 fingerprint, as `ssh-keygen -l` prints it. */
    fun fingerprint(): String? = settings.hostKey?.let { fingerprintOf(Base64.getDecoder().decode(it)) }

    fun forgetHostKey() {
        settings.hostKey = null
        disconnect()
    }

    /** Makes a new key pair for the phone; returns its authorized_keys line. */
    fun generateKey(): String {
        val pair = KeyPair.genKeyPair(JSch(), KeyPair.ECDSA, 256)
        val prv = ByteArrayOutputStream().also { pair.writePrivateKey(it) }.toByteArray()
        val pub = ByteArrayOutputStream().also { pair.writePublicKey(it, "mobile-agent") }.toString().trim()
        pair.dispose()
        settings.saveKeyPair(prv, pub)
        disconnect()
        return pub
    }

    /** Connects (or reuses the session) and reports where and with which host key. */
    suspend fun test(): String {
        val result = exec("echo connected", 20_000)
        return result.stdout.trim().ifEmpty { "connected" }
    }

    suspend fun exec(command: String, timeoutMs: Long): ExecResult = withSession { s ->
        val channel = s.openChannel("exec") as ChannelExec
        channel.setCommand(command)
        channel.inputStream = null
        val out = channel.inputStream
        val err = channel.errStream
        val stdout = CappedOutput()
        val stderr = CappedOutput()
        val buf = ByteArray(8192)
        var timedOut = false
        channel.connect(CONNECT_TIMEOUT_MS)
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                coroutineContext.ensureActive()
                var got = false
                while (out.available() > 0) { val n = out.read(buf); if (n < 0) break; stdout.write(buf, 0, n); got = true }
                while (err.available() > 0) { val n = err.read(buf); if (n < 0) break; stderr.write(buf, 0, n); got = true }
                if (channel.isClosed && out.available() == 0 && err.available() == 0) break
                if (System.currentTimeMillis() > deadline) { timedOut = true; break }
                if (!got) delay(30)
            }
        } finally {
            channel.disconnect()
        }
        ExecResult(
            exitCode = if (timedOut) -1 else channel.exitStatus,
            stdout = stdout.text(),
            stderr = stderr.text(),
            timedOut = timedOut,
            truncated = stdout.truncated || stderr.truncated,
        )
    }

    suspend fun list(path: String): List<Entry> = sftp { c ->
        c.ls(path.ifBlank { "." })
            .filter { it.filename != "." && it.filename != ".." }
            .map { Entry(it.filename, it.attrs.isDir, it.attrs.size, it.attrs.mTime * 1000L) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
    }

    /** Text of a file, cut to [max] bytes; refuses files that look binary. */
    suspend fun read(path: String, max: Int): Pair<String, Boolean> = sftp { c ->
        val size = c.stat(path).size
        val bytes = c.get(path).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() < max) {
                val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        require(bytes.none { it == 0.toByte() }) { tr("看起来是二进制文件，不能按文本读取", "This looks like a binary file; it cannot be read as text") }
        String(bytes, Charsets.UTF_8) to (size > bytes.size)
    }

    suspend fun write(path: String, text: String) = sftp { c ->
        c.put(ByteArrayInputStream(text.toByteArray()), path, ChannelSftp.OVERWRITE)
    }

    private suspend fun <T> sftp(block: (ChannelSftp) -> T): T = withSession { s ->
        val channel = s.openChannel("sftp") as ChannelSftp
        channel.connect(CONNECT_TIMEOUT_MS)
        try {
            block(channel)
        } catch (e: SftpException) {
            throw IllegalStateException(sftpMessage(e), e)
        } finally {
            channel.disconnect()
        }
    }

    private suspend fun <T> withSession(block: suspend (Session) -> T): T = withContext(Dispatchers.IO) {
        val s = lock.withLock { session?.takeIf { it.isConnected } ?: open().also { session = it } }
        try {
            block(s)
        } catch (e: IllegalStateException) {
            throw e // an SFTP error: the session is fine
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            if (!s.isConnected) lock.withLock { if (session === s) session = null }
            throw e
        }
    }

    private fun open(): Session {
        check(settings.configured) { tr("还没有设置 SSH 主机：请在「设置 › SSH」填写", "No SSH host yet: set one up under Settings › SSH") }
        val h = settings.host
        val jsch = JSch()
        jsch.hostKeyRepository = TrustOnFirstUse()
        val password = if (h.auth == SshSettings.AUTH_PASSWORD) {
            settings.password() ?: throw IllegalStateException(tr("还没有填写 SSH 密码", "No SSH password saved yet"))
        } else {
            val key = settings.privateKey()
                ?: throw IllegalStateException(tr("还没有生成手机密钥：请在「设置 › SSH」生成", "The phone has no key yet: generate one under Settings › SSH"))
            jsch.addIdentity("mobile-agent", key, null, null)
            null
        }
        val s = jsch.getSession(h.user, h.host, h.port)
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", if (password != null) "password,keyboard-interactive" else "publickey")
        if (password != null) {
            s.setPassword(password)
            s.userInfo = PasswordInfo(password)
        }
        s.serverAliveInterval = 30_000
        try {
            s.connect(CONNECT_TIMEOUT_MS)
        } catch (e: JSchChangedHostKeyException) {
            throw IllegalStateException(tr(
                "服务器的主机密钥变了（可能是重装了系统，也可能有人冒充）。确认无误后到「设置 › SSH」点「忘记主机密钥」再连接。",
                "The server's host key changed (a reinstall, or someone in between). If you trust it, tap \"Forget host key\" under Settings › SSH and connect again.",
            ))
        } catch (e: com.jcraft.jsch.JSchException) {
            val msg = e.message.orEmpty()
            throw IllegalStateException(when {
                msg.contains("Auth fail", true) || msg.contains("Auth cancel", true) ->
                    tr("登录被拒绝：检查用户名，以及服务器上是否已加入手机公钥或密码是否正确", "Login refused: check the user name, and that the phone's public key is in authorized_keys (or the password is right)")
                msg.contains("timeout", true) -> tr("连接超时：${target()}", "Timed out connecting to ${target()}")
                else -> tr("连接失败：$msg", "Connection failed: $msg")
            }, e)
        }
        return s
    }

    /** Remembers the first host key seen; any other key afterwards is CHANGED (refused, since checking is strict). */
    private inner class TrustOnFirstUse : HostKeyRepository {
        override fun check(host: String?, key: ByteArray): Int {
            val known = settings.hostKey
            val seen = Base64.getEncoder().encodeToString(key)
            if (known == null) {
                settings.hostKey = seen
                return HostKeyRepository.OK
            }
            return if (known == seen) HostKeyRepository.OK else HostKeyRepository.CHANGED
        }

        override fun add(hostkey: HostKey?, ui: UserInfo?) {}
        override fun remove(host: String?, type: String?) {}
        override fun remove(host: String?, type: String?, key: ByteArray?) {}
        override fun getKnownHostsRepositoryID(): String = "mobile-agent"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }

    /** Answers keyboard-interactive prompts with the password (servers that disable plain password auth). */
    private class PasswordInfo(private val password: String) : UserInfo, UIKeyboardInteractive {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String = password
        override fun promptPassword(message: String?): Boolean = true
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = false
        override fun showMessage(message: String?) {}
        override fun promptKeyboardInteractive(
            destination: String?, name: String?, instruction: String?, prompt: Array<out String>?, echo: BooleanArray?,
        ): Array<String> = Array(prompt?.size ?: 0) { password }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val SCROLLBACK = 100_000

        fun fingerprintOf(blob: ByteArray): String =
            "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))

        private fun sftpMessage(e: SftpException): String = when (e.id) {
            ChannelSftp.SSH_FX_NO_SUCH_FILE -> tr("文件或目录不存在", "No such file or folder")
            ChannelSftp.SSH_FX_PERMISSION_DENIED -> tr("没有权限", "Permission denied")
            else -> e.message ?: "SFTP error ${e.id}"
        }
    }
}
