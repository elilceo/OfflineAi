package com.eliceo.offlineai

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eliceo.offlineai.strings.AppStrings
import com.eliceo.offlineai.strings.Language
import com.eliceo.offlineai.strings.Strings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // The user's saved choice wins; otherwise start in Spanish if the phone's language is Spanish.
    private val _language = MutableStateFlow(
        prefs.getString(KEY_LANGUAGE, null)
            ?.let { saved -> Language.entries.firstOrNull { it.name == saved } }
            ?: if (Locale.getDefault().language == "es") Language.ES else Language.EN
    )
    val language: StateFlow<Language> = _language.asStateFlow()

    // Always matches the current language, so screens just read this.
    val strings: StateFlow<Strings> = _language
        .map { AppStrings.get(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppStrings.get(_language.value)
        )

    fun setLanguage(language: Language) {
        _language.value = language
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
    }

    private companion object {
        // Legacy file name from the AlmanoOS era. Renaming it would reset existing users' settings.
        const val PREFS_NAME = "almano_app_prefs"
        const val KEY_LANGUAGE = "language"
    }
}
