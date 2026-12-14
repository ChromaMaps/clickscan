Keystore not in this repo (it signs the app; anyone holding it can sign updates).
Keep geodeskscan.jks + keystore.properties (storeFile, storePassword, keyAlias, keyPassword) private
and copy both here before building. Same key = updates install over the old app.
