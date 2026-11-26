package com.example.mysoshaven.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.CheckInRepository
import com.example.mysoshaven.utils.SessionManager
import kotlinx.coroutines.launch

class SavedPlacesFragment : Fragment() {

    private val repository = CheckInRepository()
    private lateinit var adapter: SavedPlaceAdapter
    private var userId: Int = -1

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(R.layout.fragment_saved_places, container, false)

        userId = SessionManager(requireContext()).getUserId()

        val rv = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvSavedPlaces)
        rv.layoutManager = LinearLayoutManager(requireContext())
        adapter = SavedPlaceAdapter { place ->
            place.id?.let { deletePlace(it) }
        }
        rv.adapter = adapter

        view.findViewById<View>(R.id.btnAddPlace).setOnClickListener {
            val dialog = AddPlaceDialogFragment()
            dialog.onSave = { name, address, lat, lng -> savePlace(name, address, lat, lng) }
            dialog.show(childFragmentManager, "AddPlace")
        }

        view.findViewById<View>(R.id.btnBack).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        loadPlaces()
        return view
    }

    private fun loadPlaces() {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.getSavedPlaces(userId)
            val places = result.getOrNull() ?: emptyList()
            adapter.setData(places)

            val emptyView = view?.findViewById<View>(R.id.layoutEmpty)
            val rv = view?.findViewById<View>(R.id.rvSavedPlaces)
            if (places.isEmpty()) {
                emptyView?.visibility = View.VISIBLE
                rv?.visibility = View.GONE
            } else {
                emptyView?.visibility = View.GONE
                rv?.visibility = View.VISIBLE
            }
        }
    }

    private fun savePlace(name: String, address: String, lat: Double, lng: Double) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.addSavedPlace(userId, name, address, lat, lng)
            if (result.isSuccess) {
                Toast.makeText(requireContext(), "\"$name\" saved! You'll be notified when you arrive.", Toast.LENGTH_SHORT).show()
                loadPlaces()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Unknown error"
                android.util.Log.e("SavedPlaces", "Save failed: $err", result.exceptionOrNull())
                Toast.makeText(requireContext(), "Save failed: $err", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun deletePlace(placeId: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.deleteSavedPlace(placeId)
            if (result.isSuccess) {
                loadPlaces()
            } else {
                Toast.makeText(requireContext(), "Failed to delete place", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
