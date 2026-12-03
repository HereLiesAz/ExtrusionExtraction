# Artwork provenance

`app-icon.png` (1254 x 1254, RGB, no embedded metadata) is the source image for every platform icon:

| Derived file | Used by |
| --- | --- |
| `androidApp/src/main/res/mipmap-*/ic_launcher.png` | legacy Android launcher icons |
| `androidApp/src/main/res/drawable-nodpi/ic_launcher_background.png` | adaptive icon background layer (`mipmap-anydpi-v26/ic_launcher.xml`) |
| `desktopApp/icons/icon.png`, `icon.ico`, `icon.icns` | Windows, Linux and macOS installers and window icon |

## What is recorded

The image was added in commit `b7b6030` (2026-11-25, "Use approved monochrome face-grid artwork for all platform icons"). The
repository records that it was approved. It does not record who made it, with what tool, from what source material, or under
what terms. The PNG carries no author, tool or licence metadata.

## What is not known, and must be filled in by the rights holder

These are facts only the owner can state. Until they are filled in, treat the icon as *all rights reserved by the repository
owner* and do not assume it is covered by the Apache-2.0 licence in `LICENSE` (which covers the source code).

~~~text
Author / rights holder:
Created with (tool, model or application; if a generative tool was used, its name, version and terms of use):
Source material and any third-party content in it (fonts, photographs, stock, other artwork), with their licences:
Licence for the image itself (for example Apache-2.0, CC BY 4.0, all rights reserved):
Date created:
~~~

`THIRD_PARTY_NOTICES.md` lists the third-party components this project ships. The icon is not on that list because nothing in
the repository says it is third-party; if the answers above show that it is, add it there.

## Regenerating the derived icons

No script in the repository produces the derived files; they were committed as binaries. If `app-icon.png` changes, the
Android and desktop icons above have to be regenerated and committed together with it.
