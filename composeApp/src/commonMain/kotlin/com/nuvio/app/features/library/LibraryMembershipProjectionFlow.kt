package com.nuvio.app.features.library

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Per-visible-title observation of a shared index, not a database observer per poster. */
internal fun libraryMembershipBadgesFlow(
    identity: LibraryContentIdentity?,
    indexes: Flow<LibraryMembershipIndex>,
    displaySettings: Flow<LibraryDisplaySettingsUiState>,
    respectAppearance: Boolean = true,
): Flow<List<LibraryMembershipBadge>> = combine(indexes, displaySettings) { index, settings ->
    if (!respectAppearance || settings.showLibraryBadges) index.badgesFor(identity) else emptyList()
}.distinctUntilChanged()
