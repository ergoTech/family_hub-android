# Only what no library's own rules cover. kotlinx.serialization needs nothing here: its rules come with it, and the app
# names every serializer directly (`X.serializer()`).

# ML Kit creates its registrars by the names in the manifest, with the no-argument constructor. The rule that comes with
# firebase-components keeps the classes only: AGP 9 runs R8 with strict keep rules, where that no longer keeps the
# constructor. Without it ML Kit finds no scanner and the QR screen crashes.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
