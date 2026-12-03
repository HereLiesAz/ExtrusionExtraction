# Third-party notices

Extrusion Extraction itself is licensed under the Apache License 2.0 (see [LICENSE](LICENSE)). The installers, the Android APK, the
web distribution and the Colab worker redistribute or embed the third-party components below. Each is used
under its own licence; this file lists them with licence name, upstream source and, where the licence requires
the text to travel with the software, the licence text.

This file is shipped with every artifact: next to the MSI/DMG/DEB payload (`resources/THIRD_PARTY_NOTICES.md`
and `resources/licenses/`), in the APK (`assets/THIRD_PARTY_NOTICES.md` and `assets/licenses/`), in the web
distribution (`THIRD_PARTY_NOTICES.md` and `licenses/` at the site root, beside `index.html`) and in the Colab worker (`worker/THIRD_PARTY_NOTICES.md`, `worker/licenses/`).
The complete Apache License 2.0 text is in [licenses/Apache-2.0.txt](licenses/Apache-2.0.txt) and the complete
SIL Open Font License text for the Azrienoch typeface is in [licenses/Azrienoch-OFL.txt](licenses/Azrienoch-OFL.txt).

Scope and honesty: the component list was assembled from the resolved runtime classpaths of `:desktopApp` and
`:androidApp`, the embedded files of the convey and ONNX Runtime artifacts, and the pinned native build
(`scripts/build_skintokens.py`). Transitive Apache-2.0 libraries are listed by family rather than one by one, and
the native Skia/Skiko stack's own bundled sub-libraries have not been audited individually.

## Components redistributed in the application

| Component | Version / pin | Licence | Source |
| --- | --- | --- | --- |
| convey (Conveyance design system) | commit `691365e6c363708097ae6ea559f9b3bf063b69f9` (`gradle/libs.versions.toml`) | Apache-2.0 | https://github.com/HereLiesAz/convey |
| Azrienoch typeface (inside convey) | v1.2.0 (`azrienoch_vf.ttf`, 2 MB) | SIL OFL 1.1 (full text below) | https://github.com/HereLiesAz/Azrienoch |
| Princeton WordNet 3.0 data (inside convey) | 3.0 | WordNet licence (full text below) | https://wordnet.princeton.edu/ |
| VerbNet 3.3-derived lookup table (inside convey) | 3.3 | "Distributed with permission of the author" (see below) | https://verbs.colorado.edu/verbnet/ |
| Material 3 Expressive shape geometry (port inside convey) | AOSP `MaterialShapes.kt` | Apache-2.0 | https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/MaterialShapes.kt |
| AndroidX Graphics Shapes | via convey | Apache-2.0 | https://developer.android.com/jetpack/androidx/releases/graphics |
| Compose Multiplatform (runtime, foundation, ui, animation, material, material3, resources) | 1.12.2 | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform |
| AndroidX / Jetpack (activity, browser, lifecycle, savedstate, core, collection, annotation, window, emoji2, profileinstaller, startup, tracing, ...) | per resolved classpath | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Skiko (desktop Compose rendering) | 0.150.2 | Apache-2.0; embeds Skia, BSD-3-Clause (below) | https://github.com/JetBrains/skiko |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlin-dom-api-compat | 2.4.21 / 1.10.2 / 1.8.1 | Apache-2.0 | https://github.com/JetBrains/kotlin, https://github.com/Kotlin/kotlinx.coroutines, https://github.com/Kotlin/kotlinx.serialization |
| JetBrains annotations, JBR API, JSpecify, Guava `listenablefuture`/`failureaccess` | per resolved classpath | Apache-2.0 | https://github.com/JetBrains/java-annotations, https://github.com/jspecify/jspecify, https://github.com/google/guava |
| ONNX Runtime (Java API and native libraries) | 1.22.0 | MIT (below); its own `ThirdPartyNotices.txt` is shipped as `licenses/onnxruntime-ThirdPartyNotices.txt` | https://github.com/microsoft/onnxruntime |
| Google Play services Auth (Android only) | 22.0.0 | Android Software Development Kit License (as declared in its POM) | https://developer.android.com/studio/terms.html |
| OpenJDK runtime (desktop installers, Colab worker) | JDK 21 / 17 via jlink/jpackage | GPL-2.0 with Classpath Exception; the runtime image carries its own `legal/` directory | https://openjdk.org/legal/gplv2+ce.html |

Optional native SkinTokens rigging library (present only in builds made with `-PskinTokensSource` /
`-PskinTokensNativeDir`, see [docs/SKINTOKENS.md](docs/SKINTOKENS.md)):

| Component | Pin | Licence | Source |
| --- | --- | --- | --- |
| SkinTokens C++ runtime (`skin-tokens.cpp`) | `43aac7b0fe45f5cd802365e6964c13bfc5e5fb52` | Apache-2.0 | https://github.com/localai-org/skin-tokens.cpp |
| GGML | `8c63e70982c95ceb862e3a1073a2c1beef75d60a` | MIT (below) | https://github.com/ggml-org/ggml |
| nlohmann/json (header-only, compiled in) | `9cca280a4d0ccf0c08f47a99aa71d1b0e52f8d03` (v3.11.3) | MIT (below) | https://github.com/nlohmann/json |
| GCC runtime `libstdc++.so.6`, `libgcc_s.so.1` (Colab Linux worker only) | build host's | GPL-3.0 with GCC Runtime Library Exception | https://gcc.gnu.org/onlinedocs/libstdc++/manual/license.html |

The native build also installs the upstream `skintokens-LICENSE` and `ggml-LICENSE` files into
`common/licenses/` beside the libraries.

## Models: downloaded by the user, not redistributed

No model weights are bundled in any installer, APK, web distribution or worker archive; they are fetched from
the pinned sources after the user asks for them, with SHA-256 verification. Their licences are recorded here
for completeness (details and revisions in [docs/MODEL_PROVENANCE.md](docs/MODEL_PROVENANCE.md)).

| Model | Licence | Source |
| --- | --- | --- |
| Depth Anything 3 (DA3-BASE) and its four-view ONNX export | Apache-2.0 | https://github.com/ByteDance-Seed/Depth-Anything-3, https://huggingface.co/Heliosoph/da3-base-4view-onnx |
| U2-Net (u2netp ONNX asset) | Apache-2.0 (weights); MIT (rembg ONNX distribution code) | https://github.com/xuebinqin/U-2-Net, https://github.com/danielgatis/rembg |
| SkinTokens F16 GGUF weights | MIT (as labelled by the publisher) | https://huggingface.co/LocalAI-io/SkinTokens-GGUF, https://huggingface.co/VAST-AI/SkinTokens |

## Licence texts

### Apache License 2.0

Applies to convey, Compose Multiplatform, AndroidX, Skiko, Kotlin and kotlinx, the SkinTokens C++ runtime and
the other Apache-2.0 components above. Full text: [licenses/Apache-2.0.txt](licenses/Apache-2.0.txt).

### Azrienoch typeface: SIL Open Font License 1.1

`azrienoch_vf.ttf` inside the convey artifact is Azrienoch (version 1.2.0), a Modified Version of Jost
(https://github.com/indestructible-type) with glyphs derived from Arimo (https://github.com/googlefonts/arimo),
used unmodified. The licence text below is reproduced verbatim from the OFL.txt of the Azrienoch v1.2 release
(also at [licenses/Azrienoch-OFL.txt](licenses/Azrienoch-OFL.txt)); it travels with the font in every artifact.

~~~text
Copyright 2020 The Jost Project Authors (https://github.com/indestructible-type)
Copyright 2020 The Arimo Project Authors (https://github.com/googlefonts/arimo)
Copyright 2026 The Azrienoch Project Authors

Azrienoch is a Modified Version of Jost: it reuses Jost's own outlines,
sampled across its own weight axis, and adds a new variable serif axis
(SERF) that grows a slab foot from nothing, a new grade axis (GRAD),
and Helvetica-inspired terminal/counter adjustments. 'c'/'e'/'s' are
additionally derived from/sourced from Arimo. See README.md for
details, third_party/jost/OFL.txt for Jost's own license text and
authors, and third_party/arimo/OFL.txt for Arimo's.

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
http://scripts.sil.org/OFL


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded,
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
~~~

### Princeton WordNet 3.0

The convey artifact embeds WordNet's lemma index, domains and glosses. The WordNet licence requires this notice
to appear on all copies of the database:

~~~text
This software and database is being provided to you, the LICENSEE, by Princeton University
under the following license. By obtaining, using and/or copying this software and database,
you agree that you have read, understood, and will comply with these terms and conditions.:

Permission to use, copy, modify and distribute this software and database and its
documentation for any purpose and without fee or royalty is hereby granted, provided that you
agree to comply with the following copyright notice and statements, including the disclaimer,
and that the same appear on ALL copies of the software, database and documentation, including
modifications that you make for internal use or for distribution.

WordNet 3.0 Copyright 2006 by Princeton University. All rights reserved.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON UNIVERSITY MAKES NO
REPRESENTATIONS OR WARRANTIES, EXPRESS OR IMPLIED. BY WAY OF EXAMPLE, BUT NOT LIMITATION,
PRINCETON UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF MERCHANTABILITY OR FITNESS FOR
ANY PARTICULAR PURPOSE OR THAT THE USE OF THE LICENSED SOFTWARE, DATABASE OR DOCUMENTATION
WILL NOT INFRINGE ANY THIRD PARTY PATENTS, COPYRIGHTS, TRADEMARKS OR OTHER RIGHTS.

The name of Princeton University or Princeton may not be used in advertising or publicity
pertaining to distribution of the software and/or database. Title to copyright in this
software, database and any associated documentation shall at all times remain with Princeton
University and LICENSEE agrees to preserve same.
~~~

### VerbNet 3.3

convey embeds only a table computed from VerbNet at build time (WordNet synset offset to verb class); no VerbNet
text is included. VerbNet is distributed with permission of its author, Karin Kipper-Schuler
(https://verbs.colorado.edu/verbnet/).

### ONNX Runtime: MIT

~~~text
MIT License

Copyright (c) Microsoft Corporation

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
~~~

### GGML: MIT

~~~text
MIT License

Copyright (c) 2023-2026 The ggml authors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
~~~

### nlohmann/json: MIT

~~~text
MIT License 

Copyright (c) 2013-2022 Niels Lohmann

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
~~~

### Skia: BSD 3-Clause

Skiko links Google's Skia graphics library (https://skia.org/). Skia's licence, from its repository root:

~~~text
Copyright (c) 2011 Google Inc. All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

  * Redistributions of source code must retain the above copyright
    notice, this list of conditions and the following disclaimer.

  * Redistributions in binary form must reproduce the above copyright
    notice, this list of conditions and the following disclaimer in
    the documentation and/or other materials provided with the
    distribution.

  * Neither the name of the copyright holder nor the names of its
    contributors may be used to endorse or promote products derived
    from this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
"AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT
OWNER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL,
SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT
LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
~~~
