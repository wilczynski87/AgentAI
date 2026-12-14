package aiagent.core.permission

/**
 * Poziom uprawnienia przypisany do operacji.
 * Etap 1 tylko go zapisuje. Nie ma silnika, który by go egzekwował.
 */
enum class PermissionLevel {
    READ,
    WRITE,
    EXECUTE,
}
