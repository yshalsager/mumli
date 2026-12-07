# Used only for emulator test builds (-PtestX86). The instrumentation test calls these
# library classes directly; R8 would otherwise strip members the app itself never uses.
-keepclassmembers class androidx.core.view.ViewCompat { static boolean isAccessibilityHeading(android.view.View); }
-keepclassmembers class com.google.android.material.button.MaterialButton { *; }
-keepclassmembers class com.google.android.material.textfield.MaterialAutoCompleteTextView { *; }
-keepclassmembers class com.google.android.material.textfield.TextInputLayout { *; }
