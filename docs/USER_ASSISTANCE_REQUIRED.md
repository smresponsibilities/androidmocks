# User assistance required

Only tasks requiring hardware/authority are requested. Engineering owns code, CI, artifacts, dependency review, docs, test fixtures and official policy research.

| Action | Evidence to return | Blocks |
| --- | --- | --- |
| Install preview APK on physical Android; execute physical plan | Model/GPU, OS, pass/fail and redacted recording/logs | Physical release gate |
| Provide or test real SDR AVC/HEVC and known HDR examples (synthetic/non-sensitive preferred) | Codec/transfer metadata, result and rejection screen | Video release gate |
| Choose GitHub preview vs public GitHub/Play distribution, package identity | Explicit choice | Production signing/distribution |
| Generate and securely retain permanent signing key offline or select approved signing workflow | Confirmation and public certificate fingerprint only; never key/password | Update-compatible release |
| Optional matched PoseKit still/video comparison using same synthetic input | Exported files, no proprietary assets reused | Quality comparison, not mandatory store submission |

No request for manual repo audit or CI inspection. Physical second GPU can be borrowed or obtained through authorized testing; do not claim it was tested.

## Maintainer actions after engineering validation

No manual repository or CI work is requested. Once a new validated preview is available, install it on a physical Android phone, report model/Android version and test offline photo import, still export, recording playback/export and ten-image batch cancellation. Report failures with non-sensitive logs/screenshots. Before public distribution, choose the channel and retain a permanent signing key offline; never upload the key or password here. A second GPU family, actual 16KB runtime and real SDR/HDR corpus may still be needed; emulator evidence is not a substitute. No immediate maintainer action blocks the independent codec work.

## Production release signing setup

The candidate Gradle configuration accepts an existing maintainer-controlled keystore outside the checkout using four environment variables: ANDROIDMOCKS_KEYSTORE_PATH (absolute path), ANDROIDMOCKS_KEYSTORE_PASSWORD, ANDROIDMOCKS_KEY_ALIAS, ANDROIDMOCKS_KEY_PASSWORD. Set them securely in the local environment, never commit them or send them in chat. All four must be present or all absent. Ordinary CI remains unsigned and uses disposable isolated preview signing; the candidate configuration needs a full target build and signed install/upgrade validation before production use. The public certificate SHA-256 fingerprint, not the private key or credentials, is sufficient for the release record. Confirm distribution channel and package identity before creating the permanent key.
