package com.novaos.runtime

import kotlinx.serialization.Serializable

@Serializable
data class Diagnosis(val title: String, val advice: String) {
    companion object {
        private val missingDll = Regex("Library ([\\w.+-]+\\.(?:dll|DLL)).*not found")

        /** Turns an exit into something the user can act on. Null means the program ended normally. */
        fun of(code: Int, hostError: String?, log: List<String>, windowShown: Boolean): Diagnosis? {
            val missing = log.firstNotNullOfOrNull { missingDll.find(it)?.groupValues?.get(1) }
            return when {
                hostError == "start-timeout" -> Diagnosis(
                    "Program nie pokazał okna",
                    "Nic nie pojawiło się przez ${WindowsSession.START_TIMEOUT_SECONDS / 60} minuty, więc NOVA zakończyła proces. Spróbuj profilu Stabilny we właściwościach programu.",
                )
                hostError == "display-timeout" -> Diagnosis(
                    "Ekran programu nie wystartował",
                    "Zamknij inne aplikacje, aby zwolnić pamięć, i spróbuj ponownie. Szczegóły są w dzienniku.",
                )
                missing != null -> Diagnosis(
                    "Brakuje biblioteki $missing",
                    "Zainstaluj w tym samym środowisku pakiet, który ją zawiera (np. Visual C++ Redistributable), albo skopiuj ją obok pliku programu.",
                )
                code == 137 || code == 9 -> Diagnosis(
                    "Android zakończył proces",
                    "Zwykle oznacza to brak pamięci albo limit procesów w tle. Zamknij inne aplikacje i włącz w opcjach programisty „Wyłącz ograniczenia procesów podrzędnych”.",
                )
                log.any { "Bad system call" in it } || code == 159 -> Diagnosis(
                    "Android zablokował wywołanie systemowe",
                    "Silnik użył funkcji niedozwolonej dla aplikacji. Wyeksportuj raport w Diagnostyce.",
                )
                log.any { "Permission denied" in it && "proot" in it } || code == 126 -> Diagnosis(
                    "Silnik nie ma prawa się uruchomić",
                    "Usuń i zainstaluj ponownie silnik w Ustawienia > Silnik Windows.",
                )
                hostError != null -> Diagnosis("Nie udało się uruchomić silnika", hostError)
                log.any { "Unhandled exception" in it || "Unhandled page fault" in it } -> Diagnosis(
                    "Program uległ awarii",
                    "Spróbuj profilu Stabilny we właściwościach programu. Szczegóły są w dzienniku.",
                )
                code != 0 && !windowShown -> Diagnosis(
                    "Program zakończył się z kodem $code",
                    "Nie pokazał żadnego okna. Dziennik zawiera ostatnie komunikaty Wine.",
                )
                else -> null
            }
        }
    }
}
