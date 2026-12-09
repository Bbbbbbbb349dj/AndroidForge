"""Supplementary source guards. These are not a substitute for Kotlin/Compose/runtime tests."""
import unittest
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
COMMON = ROOT / 'composeApp/src/commonMain/kotlin/com/nuvio/app'

class LibraryBadgeWiringTest(unittest.TestCase):
    def test_shared_renderers_receive_stable_identity(self):
        for path in ('features/home/components/HomePosterCard.kt', 'features/home/components/PosterGrid.kt',
                     'features/catalog/CatalogScreen.kt', 'features/collection/FolderDetailScreen.kt',
                     'features/details/components/DetailHero.kt', 'features/details/components/TabletDetailHero.kt'):
            text = (COMMON / path).read_text()
            self.assertIn('LibraryContentIdentity(', text, path)
        shared = (COMMON / 'core/ui/ShelfComponents.kt').read_text()
        self.assertEqual(2, shared.count('LibraryMembershipBadges(libraryIdentity)'))

    def test_poster_never_queries_storage_or_network(self):
        text = (COMMON / 'core/ui/LibraryMembershipBadges.kt').read_text()
        for forbidden in ('loadPayload', 'savePayload', 'getMembershipSnapshot', 'MetaDetailsRepository', 'ensureLoaded'):
            self.assertNotIn(forbidden, text)
        projection = (COMMON / 'features/library/LibraryMembershipProjectionFlow.kt').read_text()
        self.assertIn('distinctUntilChanged()', projection)
        self.assertIn('collectAsStateWithLifecycle', text)

    def test_library_projection_is_not_limited_to_active_source(self):
        text = (COMMON / 'features/library/LibraryRepository.kt').read_text()
        self.assertIn('connectedLibraryProviders().map { it.snapshot() }', text)
        self.assertIn('localItems = localSnapshot.items', text)
        self.assertIn('localState.runIfCurrent(localSnapshot)', text)

    def test_folder_cache_is_profile_scoped_and_does_not_request_data(self):
        text = (COMMON / 'features/library/LibraryRepository.kt').read_text()
        self.assertIn('profileId != ProfileRepository.activeProfileId', text)
        self.assertIn('source !in folder?.resolvedSources.orEmpty()', text)
        text = (COMMON / 'features/library/LibraryFolderMembershipCache.kt').read_text()
        self.assertNotIn('http', text.lower())
        self.assertIn('it.source in sources', text)

if __name__ == '__main__':
    unittest.main()
