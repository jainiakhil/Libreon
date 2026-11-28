# Publishing outside GitHub

Research from 2026-11-28, read from each store's own documentation. Nothing was submitted and no one was contacted.

## F-Droid (main repository)

**Not possible as the repository stands; possible later with work.**

- F-Droid builds every app itself from public source. Prebuilt binaries are only accepted from trusted sources (Debian, named Maven repositories). Our two engines fail this today:
  - **LibreOffice** is built in WSL by `native/lok/*.sh`, and the result in `third_party/lok` is not in git. There is a precedent for building it on F-Droid: *LibreOffice Viewer* (`org.documentfoundation.libreoffice`) runs a 12-hour `make` with `make fetch` and repacked tarballs. Our build also needs the Collabora Online front-end (node/npm), which is a known trouble spot.
  - **PDFium** comes from `bblanchon/pdfium-binaries`, which is not a trusted source. It would have to be built from source (a Chromium-style checkout with gn and ninja). No existing F-Droid recipe was found.
- **Signing:** F-Droid can ship our own signature (`Binaries:` and `AllowedAPKSigningKeys:`) only when its build matches ours byte for byte, which is unrealistic for LibreOffice and PDFium. Expect F-Droid to sign with its own key, so people coming from GitHub APKs would need to uninstall and reinstall once.
- **AI policy:** none adopted. A proposed interim policy "neither endorses nor prohibits" AI-assisted development (fdroid/admin#699). A proposed anti-feature (fdroid/admin#641) concerns AI *features* inside apps, which Libreon has none of.
- **Needed before submitting:**
  - Scripts that build both engines non-interactively on Debian, with every download pinned.
  - Fastlane metadata in `fastlane/metadata/android/en-US/`: title, short and full description, icon, screenshots, and `changelogs/<versionCode>.txt`.
  - A version code per ABI.
  - A local `fdroid build` that passes.
  - Then a merge request to `fdroiddata` with `metadata/dev.libreon.app.yml`.
- Sources: <https://f-droid.org/docs/Inclusion_Policy/>, <https://f-droid.org/docs/Reproducible_Builds/>, <https://f-droid.org/docs/Build_Metadata_Reference/>, <https://gitlab.com/fdroid/fdroiddata/-/raw/master/metadata/org.documentfoundation.libreoffice.yml>

## IzzyOnDroid

**Not eligible.**

- **AI-written code.** The inclusion policy says the repository is "strongly opposed to apps which are fully or in part created by generative AI tools" and that "vibe-coded apps will be rejected". The request template asks which LLMs wrote code. Using LLMs for research or for the README is allowed, but AI-written code is not, even when it is reviewed and disclosed.
- **Size.** The repository usually allows up to 30 MB per app; ours is about 115 MB per ABI. Exceptions exist, but nothing suggests one this large.
- Otherwise we would fit: release APKs on GitHub, signed by us, with no trackers and no internet permission.
- Source: <https://izzyondroid.org/docs/general/AppInclusionPolicy/>

## Accrescent

**Closed to new developers for now.**

- Publishing is limited to allowlisted GitHub accounts, and the docs say new allowlist requests are not being accepted.
- If it opens up:
  - **Domain:** we must prove we control the domain in the app ID. For `dev.libreon.app` that is `libreon.app`, which we do not own, so a TXT record is needed.
  - **Format:** an `.apks` APK set built by us with bundletool from `bundleRelease`, signed with our own key. Accrescent never signs.
  - **Size:** up to 1 GiB.
  - **Rules:** target SDK as on Google Play, no self-updater.
  - **Updates:** uploaded by hand in the console; most publish without review.
- The Gradle ABI `splits` block is not used for bundles and may need turning off for `bundleRelease`.
- No AI policy was found.
- Sources: <https://accrescent.app/docs/guide/getting-started/new-app.html>, <https://accrescent.app/docs/guide/appendix/requirements/>

## Realistic options now

- **Obtainium**, pointed at GitHub Releases. It needs nothing from us.
- **Our own F-Droid repository** (fdroidserver, hosted on GitHub Pages or Cloudflare Pages). It has no size or AI rules, and F-Droid clients can add it with one link.
