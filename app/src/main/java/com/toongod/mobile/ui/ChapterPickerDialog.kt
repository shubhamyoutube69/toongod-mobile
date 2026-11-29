package com.toongod.mobile.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Window
import androidx.recyclerview.widget.LinearLayoutManager
import com.toongod.mobile.data.model.ChapterInfo
import com.toongod.mobile.data.util.UrlHelper
import com.toongod.mobile.databinding.DialogChapterPickerBinding

/**
 * Touch modal chapter selector triggered from the reader overlay menu or chapter footer.
 */
class ChapterPickerDialog(
    context: Context,
    private val chaptersAscending: List<ChapterInfo>,
    private val currentChapterUrl: String,
    private val readKeys: Set<String>,
    private val onChapterSelected: (ChapterInfo) -> Unit
) : Dialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogChapterPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val displayList = chaptersAscending.reversed()
        val currentKey = UrlHelper.pathKey(currentChapterUrl)

        val adapter = ChapterListAdapter { chapter ->
            dismiss()
            onChapterSelected(chapter)
        }
        val layoutManager = LinearLayoutManager(context)
        binding.recyclerPickerChapters.layoutManager = layoutManager
        binding.recyclerPickerChapters.adapter = adapter
        adapter.submitData(displayList, readKeys, currentKey)

        binding.btnClosePicker.setOnClickListener { dismiss() }

        val activePos = displayList.indexOfFirst { UrlHelper.pathKey(it.url) == currentKey }
        if (activePos >= 0) {
            layoutManager.scrollToPositionWithOffset(activePos, 160)
        }
    }
}
