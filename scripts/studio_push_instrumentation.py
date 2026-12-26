"""Fail-closed receipt for focused AndroidJUnitRunner raw instrumentation runs."""
import argparse
import json
from pathlib import Path


SUITES = {
    "studio": {
        "StudioIntegrationTest": (
            "boundedPhotoDecodeFitAndLiveReplacement",
            "transparentStillHasAlphaAndPreservesViewport",
            "gradientExportHasColorVariationAndTransparentModeExcludesIt",
            "contactShadowsKeepScreenAndTransparentExportAcrossDeviceReplacement",
            "timelineScrubUsesDisplayedPoseAndDoesNotPolluteUndo",
            "opticalFocusKeepsTransparentReadbackAndRetainedEngine",
            "launchSwitchZoomUndoWithoutRecreatingEngine",
        ),
    },
    "persistence": {
        "ProjectPersistenceTest": (
            "schemaSixMigratesAndRecoversExportPreferences",
            "persistOneRetimedMotionAndKeepItsDormantMoveAndOutputRecipe",
            "previewTakePersistsTheStillCameraWithoutReauthoringMotion",
            "confirmationSavesOnlyTrimmedMotionAndLeavesOriginalInProjectBackup",
        ),
        "RecordingFrameSourceTest": (
            "actualVfrBFramesAndAnonymousFile",
            "singleDecoderReturnsOnlyExactTrimmedMarkersAndCancelsWithoutAPartialLoop",
            "controllerCancelsOldLoopAndCommitsOnlyExplicitlyInspectedFullSizeStill",
            "cancelledBlockedProviderDoesNotHoldDecoderOrReplaceNewRecording",
            "seekLaterGopAndApplyTheContainerRotationExactlyOnce",
            "fourSecondSixtyFpsLoopRetainsEveryFrameUnderTheFixedBudget",
            "malformedAndCancelledReadLeaveNoNamedOriginal",
        ),
        "OriginalMediaRecoveryTest": (
            "repairTheSameSourceWithoutWritingProjectRevisions",
            "keepEditedSceneAndOutputAfterMissingImageAndExactRelink",
            "cancelledBlockedRelinkCannotClaimTheNextExactImage",
        ),
        "GalleryStillCommitTest": (
            "recoversAConfirmedVisibleImageWhenTheVisibilityReplyIsLost",
        ),
        "ScreenshotRegistryContractTest": (
            "restoredAndFreshPhotoResultsAreDispatchedToTheirOwnKey",
        ),
        "StillFilesProviderTest": (
            "emptyDownloadAcceptsExactPngButExistingBytesAndPipeArePreserved",
        ),
        "StillFilesRegistryTest": (
            "delayedRetiredSelectionCannotClaimTheNewSameFormatBytes",
        ),
        "StillShareProviderTest": (
            "bothStillFormatsUseOnePrivateReadOnlyUri",
        ),
    },
    "codec-probe": {
        "EncoderSurfaceProbeTest": (
            "directSwapchainPreservesPresentationTimes",
            "directSwapchainPreservesRenderedFrameIdentities",
        ),
    },
    "codec-720-diagnostic": {
        "Encoder720pProbeTest": (
            "cancelAfterNativeOutputAndRetryTheExact720pMarkerSequence",
        ),
    },
    "system-recording-picker": {
        "RecordingSystemPickerTest": (
            "heldVideoSelectionSurvivesRecreateAndOnlyReviewedFrameIsSaved",
        ),
    },
    "system-files-destination": {
        "StillSystemFilesTest": (
            "systemFilesCancelAndScopedCreateNeverOverwriteTheReturnedDocument",
        ),
    },
    "studio-motion-native": {
        "NativeMotionCandidateTest": (
            "studioMotionCancelsBeforePublicationAndRetriesExact720pWithItsScreen",
        ),
    },
}
PREFIX = "com.androidmocks.app."


def verify_instrumentation(output: str, expected: dict) -> list[str]:
    keys = {(PREFIX + cls, test) for cls, tests in expected.items() for test in tests}
    starts, finished = set(), set()
    statuses, run_codes, summaries = {}, [], []
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if sep and key in {"class", "test", "numtests"}:
                if key in statuses:
                    raise ValueError(f"duplicate status field {key}")
                statuses[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            code = line.removeprefix("INSTRUMENTATION_STATUS_CODE:").strip()
            test = (statuses.get("class"), statuses.get("test"))
            if test not in keys or statuses.get("numtests") != str(len(keys)):
                raise ValueError(f"unexpected test identity or suite size: {test}")
            if code == "1" and test not in starts:
                starts.add(test)
            elif code == "0" and test in starts and test not in finished:
                finished.add(test)
            else:
                raise ValueError(f"non-passing, unpaired, or duplicate status {code}: {test}")
            statuses = {}
        elif line.startswith("INSTRUMENTATION_CODE:"):
            run_codes.append(line.removeprefix("INSTRUMENTATION_CODE:").strip())
        elif line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:")):
            raise ValueError("instrumentation failed to run")
        elif line.startswith("OK ("):
            summaries.append(line)
    noun = "test" if len(keys) == 1 else "tests"
    if (statuses or keys != starts or keys != finished or run_codes != ["-1"]
            or summaries != [f"OK ({len(keys)} {noun})"]):
        raise ValueError("incomplete, skipped, or failed suite")
    return [f"{cls}#{test}" for cls, test in sorted(finished)]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=SUITES)
    parser.add_argument("log", type=Path, nargs="?")
    args = parser.parse_args()
    expected = SUITES[args.suite]
    if args.log is None:
        print(",".join(PREFIX + cls for cls in expected))
        return
    try:
        tests = verify_instrumentation(args.log.read_text(), expected)
    except ValueError as failure:
        parser.exit(1, f"{args.suite}: {failure}\n")
    print(json.dumps({"suite": args.suite, "passed": len(tests), "tests": tests}, indent=2))


if __name__ == "__main__":
    main()
