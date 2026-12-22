package com.chatapp.horizon.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chatapp.horizon.databinding.ActivityThemePickerBinding
import com.chatapp.horizon.databinding.ItemThemeCardBinding
import com.chatapp.horizon.utils.AppThemeHelper
import com.chatapp.horizon.utils.PastelPalettePair
import com.chatapp.horizon.utils.PastelTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ThemePickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityThemePickerBinding
    private var selectedKey: String = "slate_mist"
    private var isDarkMode: Boolean = true
    private lateinit var adapter: ThemesAdapter

    private val pickWallpaperLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { handleWallpaperPicked(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityThemePickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val currentTheme = AppThemeHelper.getTheme(this)
        selectedKey = currentTheme.key
        isDarkMode = AppThemeHelper.isDarkMode(this)

        binding.btnBack.setOnClickListener { finish() }

        binding.btnModeDark.setOnClickListener {
            if (!isDarkMode) {
                isDarkMode = true
                adapter.setDarkMode(true)
                updateLivePreview()
            }
        }

        binding.btnModeLight.setOnClickListener {
            if (isDarkMode) {
                isDarkMode = false
                adapter.setDarkMode(false)
                updateLivePreview()
            }
        }

        binding.btnApplyTheme.setOnClickListener {
            AppThemeHelper.saveTheme(this, selectedKey, isDarkMode)
            val active = getSelectedTheme()
            Toast.makeText(this, "${active.name} (${if (isDarkMode) "Dark" else "Light"}) applied", Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }

        binding.btnPickWallpaper.setOnClickListener {
            pickWallpaperLauncher.launch("image/*")
        }

        binding.btnResetWallpaper.setOnClickListener {
            getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString("chat_wallpaper_type", "default")
                .putString("chat_wallpaper", "default")
                .apply()
            Toast.makeText(this, "Wallpaper reset to theme gradient", Toast.LENGTH_SHORT).show()
        }

        adapter = ThemesAdapter(AppThemeHelper.PALETTES, selectedKey, isDarkMode) { pair ->
            selectedKey = pair.key
            updateLivePreview()
        }

        binding.rvThemes.layoutManager = GridLayoutManager(this, 2)
        binding.rvThemes.adapter = adapter
        updateLivePreview()
    }

    private fun getSelectedTheme(): PastelTheme {
        val pair = AppThemeHelper.PALETTES.firstOrNull { it.key == selectedKey } ?: AppThemeHelper.PALETTES[0]
        return if (isDarkMode) pair.dark else pair.light
    }

    private fun handleWallpaperPicked(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val inputStream = contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes()
                inputStream?.close()
                if (bytes != null && bytes.isNotEmpty()) {
                    val dest = File(filesDir, "chat_wallpaper.jpg")
                    dest.writeBytes(bytes)
                    getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("chat_wallpaper_type", "image")
                        .putString("chat_wallpaper", dest.absolutePath)
                        .apply()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ThemePickerActivity, "Custom chat wallpaper applied", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ThemePickerActivity, "Failed to set wallpaper", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun updateLivePreview() {
        val theme = getSelectedTheme()
        val density = resources.displayMetrics.density
        AppThemeHelper.applyWindowBars(window, theme)
        AppThemeHelper.applyBackground(binding.rootThemePicker, theme)

        binding.tvPickerTitle.setTextColor(theme.textPrimary)
        binding.tvSectionLabel.setTextColor(theme.textMuted)
        binding.tvWallpaperLabel.setTextColor(theme.textMuted)

        binding.btnBack.background = AppThemeHelper.makeCardDrawable(theme, density, 12f)
        binding.btnBack.setColorFilter(theme.textPrimary)

        binding.btnApplyTheme.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
        binding.btnApplyTheme.setTextColor(theme.accentText)

        // Dark / Light top toggle styling
        binding.layoutModeToggle.background = GradientDrawable().apply {
            setColor(theme.surface)
            cornerRadius = 999f
            setStroke((1f * density).toInt().coerceAtLeast(1), theme.border)
        }
        if (isDarkMode) {
            binding.btnModeDark.background = GradientDrawable().apply {
                setColor(theme.accentBg)
                cornerRadius = 999f
            }
            binding.btnModeDark.setTextColor(theme.accentText)
            binding.btnModeLight.background = null
            binding.btnModeLight.setTextColor(theme.textMuted)
        } else {
            binding.btnModeLight.background = GradientDrawable().apply {
                setColor(theme.accentBg)
                cornerRadius = 999f
            }
            binding.btnModeLight.setTextColor(theme.accentText)
            binding.btnModeDark.background = null
            binding.btnModeDark.setTextColor(theme.textMuted)
        }

        // Preview Card
        binding.cardLivePreview.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.canvasStart, theme.canvasEnd)
        ).apply {
            cornerRadius = 18f * density
            setStroke((1f * density).toInt().coerceAtLeast(1), theme.border)
        }

        binding.viewPreviewAvatar.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
        binding.tvPreviewName.setTextColor(theme.textPrimary)
        binding.tvPreviewBadge.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
        binding.tvPreviewBadge.setTextColor(theme.accentText)

        binding.tvPreviewIncoming.background = AppThemeHelper.makeIncomingBubbleDrawable(theme, density)
        binding.tvPreviewIncoming.setTextColor(theme.incomingText)

        binding.tvPreviewOutgoing.background = AppThemeHelper.makeOutgoingBubbleDrawable(theme, density)
        binding.tvPreviewOutgoing.setTextColor(theme.outgoingText)

        binding.layoutPreviewComposer.background = GradientDrawable().apply {
            setColor(theme.surface)
            cornerRadius = 24f * density
            setStroke((1f * density).toInt().coerceAtLeast(1), theme.border)
        }
        binding.tvPreviewInputHint.setTextColor(theme.textMuted)
        binding.ivPreviewSend.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
        binding.ivPreviewSend.setColorFilter(theme.accentText)

        // Wallpaper section
        binding.cardWallpaperActions.background = AppThemeHelper.makeCardDrawable(theme, density, 14f)
        binding.btnPickWallpaper.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
        binding.btnPickWallpaper.setTextColor(theme.accentText)
        binding.btnResetWallpaper.background = AppThemeHelper.makeCardDrawable(theme, density, 999f)
        binding.btnResetWallpaper.setTextColor(theme.textPrimary)
    }

    private class ThemesAdapter(
        private val items: List<PastelPalettePair>,
        private var selectedKey: String,
        private var isDark: Boolean,
        private val onSelect: (PastelPalettePair) -> Unit
    ) : RecyclerView.Adapter<ThemesAdapter.ThemeVH>() {

        inner class ThemeVH(val b: ItemThemeCardBinding) : RecyclerView.ViewHolder(b.root)

        fun setDarkMode(dark: Boolean) {
            isDark = dark
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThemeVH {
            val b = ItemThemeCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ThemeVH(b)
        }

        override fun onBindViewHolder(holder: ThemeVH, position: Int) {
            val pair = items[position]
            val theme = if (isDark) pair.dark else pair.light
            val density = holder.itemView.resources.displayMetrics.density
            val isSelected = pair.key == selectedKey

            holder.b.cardThemeItem.background = GradientDrawable().apply {
                setColor(theme.surface)
                cornerRadius = 16f * density
                setStroke(
                    ((if (isSelected) 2f else 1f) * density).toInt().coerceAtLeast(1),
                    if (isSelected) theme.outgoingStart else theme.border
                )
            }

            holder.b.frameSwatch.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(theme.canvasStart, theme.canvasEnd)
            ).apply {
                cornerRadius = 12f * density
                setStroke((1f * density).toInt().coerceAtLeast(1), theme.border)
            }

            holder.b.pillSwatchIncoming.backgroundTintList = ColorStateList.valueOf(theme.incomingStart)
            holder.b.pillSwatchOutgoing.backgroundTintList = ColorStateList.valueOf(theme.outgoingStart)

            holder.b.tvThemeName.text = theme.name
            holder.b.tvThemeName.setTextColor(theme.textPrimary)
            holder.b.tvThemeSubtitle.text = theme.subtitle
            holder.b.tvThemeSubtitle.setTextColor(theme.textMuted)

            if (isSelected) {
                holder.b.tvSelectedCheck.visibility = View.VISIBLE
                holder.b.tvSelectedCheck.backgroundTintList = ColorStateList.valueOf(theme.accentBg)
                holder.b.tvSelectedCheck.setTextColor(theme.accentText)
            } else {
                holder.b.tvSelectedCheck.visibility = View.GONE
            }

            holder.b.root.setOnClickListener {
                selectedKey = pair.key
                notifyDataSetChanged()
                onSelect(pair)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
