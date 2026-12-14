# app/libs

The `sdk` flavour needs Tuya's **security AAR** (`security-algorithm-*.aar`) in this folder.

Tuya generates that file per app: it is tied to your application id, your AppKey/AppSecret and the
SHA-256 of your signing certificate, so it cannot be shared and is not part of this repository
(`*.aar` is git-ignored).

1. On [platform.tuya.com](https://platform.tuya.com) open **App → App SDK → Development**, create
   an app with your own application id and add the SHA-256 of your signing certificate.
2. Under **Get SDK**, download the Android package and unpack `security-algorithm.tar.gz`.
3. Put the `.aar` here.

The `lite` flavour does not use this folder.
