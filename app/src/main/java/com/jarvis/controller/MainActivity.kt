package com.jarvis.controller

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private const val SERVER_PORT = 5000
        private const val CONNECT_TIMEOUT_MS = 3000
        private const val PREFS_NAME = "JarvisControllerPrefs"
        private const val KEY_RECEIVER_IP = "receiver_ip"
    }

    private lateinit var ipEditText: EditText
    private lateinit var connectButton: Button
    private lateinit var statusText: TextView
    private lateinit var sharedPrefs: SharedPreferences

    private val networkExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val socketLock = Any()

    @Volatile
    private var tcpSocket: Socket? = null

    @Volatile
    private var tcpWriter: PrintWriter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        supportActionBar?.hide()
        setContentView(R.layout.activity_main)

        ipEditText = findViewById(R.id.ipEditText)
        connectButton = findViewById(R.id.connectButton)
        statusText = findViewById(R.id.statusText)

        sharedPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedIp = sharedPrefs.getString(KEY_RECEIVER_IP, "") ?: ""
        if (savedIp.isNotEmpty()) {
            ipEditText.setText(savedIp)
            ipEditText.setSelection(savedIp.length)
        }

        connectButton.isHapticFeedbackEnabled = true
        connectButton.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

            val isCurrentlyConnected = synchronized(socketLock) {
                tcpSocket?.let { it.isConnected && !it.isClosed } == true
            }
            if (isCurrentlyConnected) {
                disconnectFromServer()
            } else {
                val ip = ipEditText.text.toString().trim()
                if (ip.isEmpty()) {
                    statusText.text = "Enter Receiver IP"
                } else {
                    sharedPrefs.edit().putString(KEY_RECEIVER_IP, ip).apply()
                    connectToServer(ip)
                }
            }
        }

        val controllerButtons: List<Pair<Int, String>> = listOf(
            R.id.btnLB to "LB",
            R.id.btnRB to "RB",
            R.id.btnLT to "LT",
            R.id.btnRT to "RT",
            R.id.btnHome to "HOME",
            R.id.btnLStick to "L_STICK",
            R.id.btnDpadUp to "DPAD_UP",
            R.id.btnDpadDown to "DPAD_DOWN",
            R.id.btnDpadLeft to "DPAD_LEFT",
            R.id.btnDpadRight to "DPAD_RIGHT",
            R.id.btnY to "Y",
            R.id.btnX to "X",
            R.id.btnB to "B",
            R.id.btnA to "A",
            R.id.btnView to "VIEW",
            R.id.btnMenu to "MENU",
            R.id.btnRStick to "R_STICK",
            R.id.btnSelect to "SELECT",
            R.id.btnStart to "START"
        )

        for ((viewId, buttonName) in controllerButtons) {
            val button = findViewById<Button>(viewId)
            button.isHapticFeedbackEnabled = true
            button.setOnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onControllerButtonPressed(buttonName)
            }
        }
    }

    private fun connectToServer(ip: String) {
        statusText.text = "Connecting..."
        connectButton.isEnabled = false

        networkExecutor.execute {
            closeSocketSilently()
            try {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(ip, SERVER_PORT), CONNECT_TIMEOUT_MS)
                val writer = PrintWriter(BufferedWriter(OutputStreamWriter(socket.getOutputStream())), true)

                synchronized(socketLock) {
                    tcpSocket = socket
                    tcpWriter = writer
                }

                runOnUiThread {
                    connectButton.isEnabled = true
                    connectButton.text = "Disconnect"
                    statusText.text = "Connected: $ip"
                }
            } catch (e: Exception) {
                closeSocketSilently()
                runOnUiThread {
                    connectButton.isEnabled = true
                    connectButton.text = "Connect"
                    statusText.text = "Failed: ${e.message ?: "Connection error"}"
                }
            }
        }
    }

    private fun disconnectFromServer() {
        connectButton.isEnabled = false
        networkExecutor.execute {
            closeSocketSilently()
            runOnUiThread {
                connectButton.isEnabled = true
                connectButton.text = "Connect"
                statusText.text = "Disconnected"
            }
        }
    }

    private fun onControllerButtonPressed(buttonName: String) {
        statusText.text = "Pressed: $buttonName"

        val targetIp = ipEditText.text.toString().trim()
        networkExecutor.execute {
            try {
                var writer: PrintWriter?
                var socket: Socket?
                synchronized(socketLock) {
                    socket = tcpSocket
                    writer = tcpWriter
                }

                if ((socket == null || socket?.isClosed == true || socket?.isConnected == false) && targetIp.isNotEmpty()) {
                    val newSocket = Socket()
                    newSocket.tcpNoDelay = true
                    newSocket.connect(InetSocketAddress(targetIp, SERVER_PORT), CONNECT_TIMEOUT_MS)
                    val newWriter = PrintWriter(BufferedWriter(OutputStreamWriter(newSocket.getOutputStream())), true)
                    synchronized(socketLock) {
                        tcpSocket = newSocket
                        tcpWriter = newWriter
                    }
                    writer = newWriter
                    runOnUiThread {
                        connectButton.text = "Disconnect"
                    }
                }

                val activeWriter = writer
                if (activeWriter != null) {
                    activeWriter.println(buttonName)
                    if (activeWriter.checkError()) {
                        throw IllegalStateException("Socket write error")
                    }
                }
            } catch (e: Exception) {
                closeSocketSilently()
                runOnUiThread {
                    connectButton.text = "Connect"
                    statusText.text = "Send failed: ${e.message ?: "Disconnected"}"
                }
            }
        }
    }

    private fun closeSocketSilently() {
        synchronized(socketLock) {
            try {
                tcpWriter?.close()
            } catch (_: Exception) {
            }
            try {
                tcpSocket?.close()
            } catch (_: Exception) {
            }
            tcpWriter = null
            tcpSocket = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        networkExecutor.execute {
            closeSocketSilently()
        }
        networkExecutor.shutdown()
    }
}
