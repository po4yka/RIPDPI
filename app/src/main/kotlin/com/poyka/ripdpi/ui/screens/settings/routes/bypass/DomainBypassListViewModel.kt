package com.poyka.ripdpi.ui.screens.settings.routes.bypass

import androidx.lifecycle.ViewModel
import com.poyka.ripdpi.data.rules.DomainBypassList
import com.poyka.ripdpi.data.rules.RuleRepository
import com.poyka.ripdpi.ui.screens.settings.main.launchSettingsWrite
import com.poyka.ripdpi.ui.screens.settings.routes.applyError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject

/**
 * Persisted rule status plus the retained, unsaved editor draft.
 */
data class DomainBypassListUiState(
    val text: String = "",
    val hasRule: Boolean = false,
    val isDraftInitialized: Boolean = false,
)

/**
 * Backs the "Domain bypass list" screen (`add-custom-domain-bypass-list-screen`). Persistence and
 * compilation live in [RuleRepository] / [DomainBypassList]. The edit buffer stays in this retained
 * state holder so an Activity recreation cannot discard unsaved user input.
 */
@HiltViewModel
class DomainBypassListViewModel
    @Inject
    constructor(
        private val ruleRepository: RuleRepository,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(DomainBypassListUiState())
        val uiState: StateFlow<DomainBypassListUiState> = _uiState.asStateFlow()

        init {
            launchSettingsWrite {
                ruleRepository.domainBypassRule().collect { rule ->
                    _uiState.update { current ->
                        if (current.isDraftInitialized) {
                            current.copy(hasRule = rule != null)
                        } else {
                            current.copy(
                                text = boundedDomainBypassDraft(DomainBypassList.toEditorText(rule)),
                                hasRule = rule != null,
                                isDraftInitialized = true,
                            )
                        }
                    }
                }
            }
        }

        fun updateDraft(text: String) {
            _uiState.update {
                it.copy(
                    text = boundedDomainBypassDraft(text),
                    isDraftInitialized = true,
                )
            }
        }

        fun clearDraft() {
            updateDraft("")
        }

        /** Compiles and persists the retained draft as the single managed bypass rule. */
        fun save(
            onFailed: () -> Unit = {},
            onSaved: (savedCount: Int) -> Unit,
        ) {
            if (!_uiState.value.isDraftInitialized) return
            launchSettingsWrite(onFailure = onFailed) {
                val result = ruleRepository.saveDomainBypassList(_uiState.value.text) { it.applyError() == null }
                if (result.cleanLines.isNotEmpty() || result.errors.isEmpty()) {
                    onSaved(result.cleanLines.size)
                }
            }
        }

        /** Promotes the managed bypass rule into a normal editable rule named [displayName]. */
        fun moveToRuleEditor(
            displayName: String,
            onResult: (moved: Boolean) -> Unit,
        ) {
            launchSettingsWrite(onFailure = { onResult(false) }) {
                onResult(ruleRepository.moveDomainBypassListToEditor(displayName))
            }
        }
    }
