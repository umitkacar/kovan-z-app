# What shrinking must leave alone, each with its reason. The libraries bring their own rules, and Android keeps the parts of the manifest
# and the names that enum valueOf asks for.

# A failed pairing shows the name of an error that has no words of its own (AppModel). Without this it would be one letter.
-keepnames class * extends java.lang.Throwable
