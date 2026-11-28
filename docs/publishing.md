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

## Google Play

**Possible.** The work is mostly paperwork plus a two-week testing period.

- **Account:**
  - One-time US$25.
  - Verification of your legal name, address, email and phone, sometimes a government ID, and access to an Android device (about 3 business days). Individuals don't need a D-U-N-S number.
- **Testing gate for new personal accounts:**
  - At least 12 testers must stay opted in to a closed test for the 14 days before you apply for production.
  - Google then usually answers within about 7 days.
- **Build:**
  - Play needs an Android App Bundle. One bundle with both ABIs fits easily: the base module limit is 500 MB, and Play splits it per ABI.
  - Turn off the Gradle ABI `splits` block for `bundleRelease`, but keep it for the GitHub APKs.
  - targetSdk 36 meets the current rule.
  - **16 KB pages:** every native library in the 1.0.0 release has 16 KB-aligned LOAD segments (checked with `llvm-readelf`), and `zipalign -c -P 16` passes. Google blocks updates without this from 1 Feb 2027.
- **Signing:**
  - Choose "use an existing key" and upload the current release key (cert `27d30715…`) with Google's PEPK tool before the first open or production release. Then Play builds and GitHub APKs share one certificate, and people can update across both.
  - Use a separate upload key for Play uploads.
  - If Google generates the key instead, Play and GitHub installs can never update each other.
- **Listing:**
  - Data safety form (declare: nothing collected or shared).
  - A privacy policy URL, which is required even when nothing is collected. It can live on libreon.pages.dev.
  - Content rating, target audience (not children), "no ads", category Productivity.
  - Icon 512×512, feature graphic 1024×500, 2–8 phone screenshots.
- **Unclear: the Buy Me a Coffee link.**
  - The Payments policy forbids leading users to payment methods other than Google Play billing, apart from listed exceptions such as tax-exempt donations. Tips are not mentioned.
  - Safest: hide the link in the Play build, or ask Play support first.
- **AI:** Play's AI policy is about AI content generated inside apps, not AI-written code.
- **Android developer verification (2026–2027):**
  - Apps installed on certified devices will need a registered developer identity, package name and signing key. This is enforced first in Brazil, Indonesia, Singapore and Thailand (from 30 Sep 2026), then worldwide in 2027.
  - A Play Console account can also register the GitHub APKs (same package and key). Worth doing either way before 2027, so GitHub installs and updates keep working.
- **Steps:**
  1. Create the account and get verified.
  2. Create the app.
  3. Add a bundle build with an upload key.
  4. Upload the app signing key with PEPK, then upload the bundle.
  5. Fill in the forms and the listing.
  6. Run the 14-day closed test with 12 or more testers.
  7. Apply for production.
  8. Register the key for the GitHub APKs.

  Use one `versionCode` counter for Play and GitHub.
- Sources: <https://support.google.com/googleplay/android-developer/answer/14151465>, <https://support.google.com/googleplay/android-developer/answer/9859372>, <https://support.google.com/googleplay/android-developer/answer/9842756>, <https://support.google.com/googleplay/android-developer/answer/9858738>, <https://developer.android.com/guide/practices/page-sizes>, <https://developer.android.com/developer-verification>
- **Not verified:** the exact Play Console menu names for uploading an existing key, whether the donation link is allowed, and when API 37 becomes the required target.

## Realistic options now

- **Obtainium**, pointed at GitHub Releases. It needs nothing from us.
- **Our own F-Droid repository** (fdroidserver, hosted on GitHub Pages or Cloudflare Pages). It has no size or AI rules, and F-Droid clients can add it with one link.
