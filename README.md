# Turni Securpol

Progetto Android organizzato per essere caricato direttamente su GitHub. Include un workflow GitHub Actions che compila automaticamente un APK di debug e lo rende scaricabile come Artifact.

## Come caricarlo su GitHub (senza Android Studio)

1. Scarica ed estrai lo ZIP sul telefono o sul computer.
2. Su GitHub crea un nuovo repository, ad esempio `turni-securpol`.
3. Apri il repository e scegli **Add file → Upload files**.
4. Carica il contenuto della cartella `TurniSecurpol_GitHub` (non caricare solo lo ZIP: carica cartelle e file mantenendo la struttura).
5. Premi **Commit changes**.

## Come ottenere l'APK da GitHub

1. Nel repository apri la scheda **Actions**.
2. Seleziona **Build Android APK**.
3. Premi **Run workflow** se non è già partito automaticamente dopo il caricamento.
4. Attendi che il workflow diventi verde.
5. Apri l'esecuzione completata e, in fondo alla pagina, scarica l'Artifact `TurniSecurpol-debug-apk`.
6. Estrai l'Artifact: dentro trovi `app-debug.apk`. Trasferiscilo sul telefono e installalo. Android potrebbe chiedere di autorizzare l'installazione da quella fonte.

## Impostazione indirizzo mittente

Nella schermata **Impostazioni** è presente il campo “Email mittente”. Puoi cambiarlo se cambi azienda; il valore viene salvato sul dispositivo. Attenzione: in questa versione il campo è già funzionante e persistente, ma la sincronizzazione Gmail non è ancora implementata, quindi non filtra ancora le email reali.

## Stato funzionale — leggere prima dell'uso

Questa è una base iniziale, non ancora l'app completa. Sono presenti l'interfaccia, il modello di calcolo delle ore e il salvataggio locale dell'indirizzo mittente. Non sono ancora implementati o verificati:
- accesso Google OAuth e selezione dell'account Gmail;
- sincronizzazione automatica/ricorrente delle email;
- download e interpretazione dei PDF;
- validazione della data stampata e gestione delle incongruenze;
- correzioni successive con storico;
- archivio PDF locale collegato al turno;
- ciclo automatico 5 giorni lavoro + 1 riposo e modifica manuale persistente.

Non usare ancora questa versione per conteggi ufficiali o per affidarsi all'importazione automatica dei turni.

## Requisiti concordati
- Mittente iniziale `turnazione_securpol2@securpolpuglia.it`, modificabile nelle impostazioni.
- Oggetto email previsto `Stampa servizi per dipendente`.
- Cercare in tutte le categorie Gmail.
- Inizio turni 1 dicembre 2026; prima email prevista il 30 novembre.
- Data stampata sul PDF autorevole; controllare coerenza giorno/data.
- Turni spezzati e notturni conservati come segmenti; 23–07 vale 8 ore sulla data stampata.
- Prime 7 ore al giorno ordinarie; eccedenza straordinaria.
- Ciclo riposo 5 lavoro + 1 riposo, da una data di riposo certa.
- Archiviazione locale dei PDF; nessuna notifica.

## Privacy Gmail
La futura integrazione dovrà usare OAuth Google, senza chiedere la password, e richiedere il solo accesso Gmail in lettura.
