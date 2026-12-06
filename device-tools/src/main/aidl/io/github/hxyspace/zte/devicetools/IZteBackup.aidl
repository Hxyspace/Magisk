package io.github.hxyspace.zte.devicetools;

interface IZteBackup {
    String[] readIdentifiers();
    boolean hasBackup();
    int applyChange(String first, String second, @nullable String replacement, @nullable String legacyPassword);
}
