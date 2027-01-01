Shizuku API 13.1.5 · MIT, RikkaW. See app/assets/Shizuku.txt.

The jars are the unmodified classes.jar entries of api, aidl, provider and shared from Maven Central. Source and instructions at https://github.com/RikkaApps/Shizuku-API. Verify the original AARs using aar.sha256.

    for name in api aidl provider shared; do
      curl -fsSL "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$name/13.1.5/$name-13.1.5.aar" -o "$name.aar"
      unzip -p "$name.aar" classes.jar | cmp - "$name.jar"
    done
    sha256sum -c aar.sha256
