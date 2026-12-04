.PHONY: ci ci-bootstrap

CI_GRADLE = ./gradlew $(CI_OFFLINE) --no-daemon --no-continue --no-parallel --max-workers=1

ci: CI_OFFLINE := --offline
ci ci-bootstrap:
	python3 tools/rebuild_hls_converter.py --verify
	python3 -m unittest discover -s tools -p test_sanitize_recorded_mocks.py
	python3 -m unittest discover -s tools -p test_download_deletion_crashes.py
	python3 -m unittest discover -s tools -p test_release_upgrade_preflight.py
	python3 tools/sanitize_recorded_mocks.py pvcpipe-extractor/extractor/src/test/resources/mocks
	$(CI_GRADLE) :buildSrc:test :ciStaticChecks
	$(CI_GRADLE) :ciJvmTests
	$(CI_GRADLE) :app:verifyRoborazziDebug --tests '*ScreenshotTest' \
		:ui:verifyRoborazziDebug --tests '*ScreenshotTest' :ciScreenshots
	$(CI_GRADLE) :ciLint
	$(CI_GRADLE) :ciAssembleDebug
	$(CI_GRADLE) :ciAssembleRelease
	python3 tools/check_playback_apk_manifest.py app/build/outputs/apk/debug app/build/outputs/apk/release
