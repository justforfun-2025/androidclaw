# nodejs-mobile prebuilt binaries

This directory holds the prebuilt Node.js shared libraries for Android from
the [nodejs-mobile](https://github.com/nicktrav/aspect-nodejs-mobile) project.

## Setup

1. Download the Android shared libraries from the
   [nodejs-mobile releases](https://github.com/nodejs-mobile/nodejs-mobile/releases) page
   (latest: v18.20.4).

2. Extract the archive and copy files into this directory:

   ```
   libnode/
   ├── include/
   │   └── node/          # Header files (node.h, v8.h, uv.h, etc.)
   └── bin/
       ├── arm64-v8a/
       │   └── libnode.so
       ├── armeabi-v7a/
       │   └── libnode.so
       └── x86_64/
           └── libnode.so
   ```

3. After copying, uncomment the `#include "node.h"` and `node::Start()` lines
   in `app/src/main/cpp/native-lib.cpp`.

4. Build normally with `./gradlew :app:assembleDebug`.
