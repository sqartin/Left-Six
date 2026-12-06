package com.pacenote.rally.ui

import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.core.net.Address
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.net.Discovery
import com.pacenote.rally.net.Lan

/** Finding the hosting phone: pick it from the ones discovered, or type its address. */
class JoinScreen(activity: MainActivity) : Screen(activity, R.layout.screen_join) {

    private val status: TextView = view.findViewById(R.id.join_status)
    private val error: TextView = view.findViewById(R.id.join_error)
    private val hosts: LinearLayout = view.findViewById(R.id.join_hosts)
    private val field: EditText = view.findViewById(R.id.join_address)
    private var connecting = false
    private var showing = true

    init {
        view.findViewById<View>(R.id.join_back).setOnClickListener { activity.showMenu() }
        view.findViewById<View>(R.id.join_connect).setOnClickListener { connectTyped() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) connectTyped()
            action == EditorInfo.IME_ACTION_GO
        }
        activity.discovery.search(::list)
    }

    override fun onLeave() {
        showing = false
        activity.discovery.stopSearch()
    }

    private fun list(found: List<Discovery.Found>) {
        if (!showing) return
        hosts.removeAllViews()
        if (!connecting) status.setText(if (found.isEmpty()) R.string.join_searching else R.string.join_found)
        for (host in found) {
            val button = Button(activity, null, 0, R.style.Button_Quiet).apply {
                text = host.name
                setOnClickListener { connect(host.address, host.name) }
            }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = activity.resources.getDimensionPixelSize(R.dimen.gap)
            hosts.addView(button, params)
        }
    }

    private fun connectTyped() {
        val address = Address.parse(field.text.toString())
        if (address == null) {
            fail(activity.getString(R.string.join_address_empty))
        } else {
            connect(address, address.toString())
        }
    }

    private fun connect(address: Address, label: String) {
        if (connecting) return
        connecting = true
        error.visibility = View.GONE
        status.text = activity.getString(R.string.join_connecting, label)
        Lan.connect(address) { link ->
            connecting = false
            when {
                // The player walked away while we were dialling.
                !showing -> link?.close()
                link == null -> {
                    status.setText(R.string.join_searching)
                    fail(activity.getString(R.string.join_failed, label))
                }
                else -> activity.joined(link)
            }
        }
    }

    private fun fail(message: String) {
        error.text = message
        error.visibility = View.VISIBLE
    }
}
