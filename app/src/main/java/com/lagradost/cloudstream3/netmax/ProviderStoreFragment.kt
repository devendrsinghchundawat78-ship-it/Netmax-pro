package com.lagradost.cloudstream3.netmax

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import com.lagradost.cloudstream3.databinding.FragmentProviderStoreBinding
import com.lagradost.cloudstream3.mvvm.observe
import com.lagradost.cloudstream3.ui.BaseFragment
import com.lagradost.cloudstream3.ui.result.FOCUS_SELF
import com.lagradost.cloudstream3.ui.result.setLinearListLayout

/**
 * User-facing NETMAX Provider Store screen.
 *
 * - Searchable list of installable plugin packages.
 * - Uses ProviderStoreViewModel → ProviderCatalog → RepositoryManager/PluginManager
 *   only through the existing public APIs.
 * - Does NOT expose repository URLs, SortCodes, plugin paths or raw manifest
 *   details to the user.
 */
class ProviderStoreFragment : BaseFragment<FragmentProviderStoreBinding>(
    BaseFragment.BindingCreator.Inflate(FragmentProviderStoreBinding::inflate)
) {
    private lateinit var vm: ProviderStoreViewModel
    private val adapter by lazy {
        ProviderStoreAdapter { item ->
            val act = activity ?: return@ProviderStoreAdapter
            vm.install(act, item)
        }
    }

    override fun fixLayout(view: View) = Unit

    override fun onBindingCreated(binding: FragmentProviderStoreBinding, savedInstanceState: Bundle?) {
        vm = ViewModelProvider(this)[ProviderStoreViewModel::class.java]

        binding.providerList.layoutManager = LinearLayoutManager(requireContext())
        binding.providerList.adapter = adapter
        binding.providerList.setLinearListLayout(
            isHorizontal = false,
            nextUp = FOCUS_SELF,
            nextDown = FOCUS_SELF,
            nextRight = FOCUS_SELF,
            nextLeft = FOCUS_SELF,
        )

        binding.providerToolbar.setNavigationOnClickListener {
            dispatchBackPressed()
        }

        // Search — debounced in the ViewModel.
        binding.providerSearch.doAfterTextChanged { text ->
            vm.search(text?.toString())
        }
        binding.providerSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                binding.providerSearch.clearFocus()
                true
            } else false
        }

        observe(vm.state) { state ->
            binding.providerLoading.isVisible = state.loading
            adapter.submitList(state.filtered)
            binding.providerEmpty.isVisible =
                !state.loading && state.filtered.isEmpty() && state.error == null
            binding.providerList.isVisible = state.filtered.isNotEmpty()
        }

        if (vm.state.value == null || vm.state.value?.items.isNullOrEmpty()) {
            vm.load()
        }
    }
}
