package kz.kbtu.releaseflow.ui

import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kz.kbtu.releaseflow.ReleaseFlowApplication
import kz.kbtu.releaseflow.ui.screens.AddAppViewModel
import kz.kbtu.releaseflow.ui.screens.AppDetailsViewModel
import kz.kbtu.releaseflow.ui.screens.AuthViewModel
import kz.kbtu.releaseflow.ui.screens.BuildLogViewModel
import kz.kbtu.releaseflow.ui.screens.EditAppViewModel
import kz.kbtu.releaseflow.ui.screens.EditReleaseViewModel
import kz.kbtu.releaseflow.ui.screens.GitHubReleasesViewModel
import kz.kbtu.releaseflow.ui.screens.GitLabReleasesViewModel
import kz.kbtu.releaseflow.ui.screens.PipelineViewModel
import kz.kbtu.releaseflow.ui.screens.ProfileViewModel
import kz.kbtu.releaseflow.ui.screens.SettingsViewModel

/**
 * The factory every screen uses: `viewModel(factory = AppViewModelProvider.Factory)`.
 * Each initializer pulls its dependencies from the [ReleaseFlowApplication]'s container and,
 * where a screen has an argument, a `SavedStateHandle` that already holds the route arguments.
 */
object AppViewModelProvider {
    val Factory = viewModelFactory {
        initializer {
            ReleaseViewModel(container().releaseRepository, container().settingsRepository, container().ciRepository, container().authRepository)
        }
        initializer {
            AddAppViewModel(container().releaseRepository, container().storeRepository, container().settingsRepository, container().authRepository)
        }
        initializer {
            AuthViewModel(container().authRepository)
        }
        initializer {
            ProfileViewModel(container().authRepository)
        }
        initializer {
            AppDetailsViewModel(
                this.createSavedStateHandle(),
                container().releaseRepository,
                container().storeRepository,
                container().settingsRepository,
                container().ciRepository,
                container().shippedVersionImporter,
                container().authRepository,
            )
        }
        initializer {
            GitHubReleasesViewModel(this.createSavedStateHandle(), container().releaseRepository, container().storeRepository)
        }
        initializer {
            EditAppViewModel(this.createSavedStateHandle(), container().releaseRepository, container().authRepository)
        }
        initializer {
            EditReleaseViewModel(this.createSavedStateHandle(), container().releaseRepository, container().authRepository)
        }
        initializer {
            BuildLogViewModel(this.createSavedStateHandle(), container().releaseRepository, container().buildLogSocket)
        }
        initializer {
            GitLabReleasesViewModel(this.createSavedStateHandle(), container().releaseRepository, container().ciRepository, container().shippedVersionImporter, container().authRepository)
        }
        initializer {
            PipelineViewModel(this.createSavedStateHandle(), container().releaseRepository, container().ciRepository)
        }
        initializer {
            SettingsViewModel(container().settingsRepository, container().syncScheduler, container().releaseRepository, container().ciRepository, container().authRepository)
        }
    }
}

/** The Application that owns the container; `APPLICATION_KEY` is provided by the Activity's ViewModelStore. */
private fun CreationExtras.container() = (this[APPLICATION_KEY] as ReleaseFlowApplication).container
