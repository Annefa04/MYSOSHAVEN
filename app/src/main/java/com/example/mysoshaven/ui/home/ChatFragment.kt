package com.example.mysoshaven.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.utils.SessionManager
import com.google.android.material.floatingactionbutton.FloatingActionButton

data class ChatMessage(
    val senderName: String,
    val message: String,
    val time: String,
    val isSentByMe: Boolean
)

class ChatFragment : Fragment() {

    private lateinit var rvChatMessages: RecyclerView
    private lateinit var etMessage: EditText
    private lateinit var btnSendMessage: FloatingActionButton
    private lateinit var tvChatGroupName: TextView
    private lateinit var btnBackChat: ImageButton
    
    private val messages = mutableListOf<ChatMessage>()
    private lateinit var adapter: ChatAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_chat, container, false)
        
        rvChatMessages = view.findViewById(R.id.rvChatMessages)
        etMessage = view.findViewById(R.id.etMessage)
        btnSendMessage = view.findViewById(R.id.btnSendMessage)
        tvChatGroupName = view.findViewById(R.id.tvChatGroupName)
        btnBackChat = view.findViewById(R.id.btnBackChat)
        
        val groupName = arguments?.getString("groupName") ?: "Family Circle"
        tvChatGroupName.text = groupName
        
        setupRecyclerView()
        loadDummyMessages()
        
        btnSendMessage.setOnClickListener {
            val text = etMessage.text.toString()
            if (text.isNotEmpty()) {
                sendMessage(text)
                etMessage.setText("")
            }
        }
        
        btnBackChat.setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        
        return view
    }

    private fun setupRecyclerView() {
        adapter = ChatAdapter(messages)
        rvChatMessages.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        rvChatMessages.adapter = adapter
    }

    private fun loadDummyMessages() {
        messages.add(ChatMessage("System", "Welcome to the group chat!", "10:00 AM", false))
        messages.add(ChatMessage("Biha", "Hey guys, just arrived home.", "10:05 AM", false))
        messages.add(ChatMessage("Me", "Glad you are safe!", "10:06 AM", true))
        adapter.notifyDataSetChanged()
        rvChatMessages.scrollToPosition(messages.size - 1)
    }

    private fun sendMessage(text: String) {
        val newMessage = ChatMessage("Me", text, "Just now", true)
        messages.add(newMessage)
        adapter.notifyItemInserted(messages.size - 1)
        rvChatMessages.scrollToPosition(messages.size - 1)
        
        // In real app, send to Supabase here
        Toast.makeText(requireContext(), "Message sent online!", Toast.LENGTH_SHORT).show()
    }
}
