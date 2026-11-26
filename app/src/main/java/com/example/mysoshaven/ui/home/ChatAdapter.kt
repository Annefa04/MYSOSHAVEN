package com.example.mysoshaven.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R

class ChatAdapter(private val messages: List<ChatMessage>) : RecyclerView.Adapter<ChatAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val layoutSent: LinearLayout = view.findViewById(R.id.layoutSent)
        val tvSentMessage: TextView = view.findViewById(R.id.tvSentMessage)
        val tvSentTime: TextView = view.findViewById(R.id.tvSentTime)
        
        val layoutReceived: LinearLayout = view.findViewById(R.id.layoutReceived)
        val tvReceivedSender: TextView = view.findViewById(R.id.tvReceivedSender)
        val tvReceivedMessage: TextView = view.findViewById(R.id.tvReceivedMessage)
        val tvReceivedTime: TextView = view.findViewById(R.id.tvReceivedTime)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chat_message, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val message = messages[position]
        
        if (message.isSentByMe) {
            holder.layoutSent.visibility = View.VISIBLE
            holder.layoutReceived.visibility = View.GONE
            holder.tvSentMessage.text = message.message
            holder.tvSentTime.text = message.time
        } else {
            holder.layoutSent.visibility = View.GONE
            holder.layoutReceived.visibility = View.VISIBLE
            holder.tvReceivedSender.text = message.senderName
            holder.tvReceivedMessage.text = message.message
            holder.tvReceivedTime.text = message.time
        }
    }

    override fun getItemCount(): Int = messages.size
}
