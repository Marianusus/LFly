# LFly — Informativa sulla privacy / Privacy policy

*Ultimo aggiornamento / Last updated: 22 dicembre 2026*

## Italiano

LFly è un lettore musicale gratuito e open source per Android e computer. Questa pagina spiega quali dati usa e perché.

**Chi gestisce i dati.** Progetto LFly, un progetto indipendente che realizza l'app e gestisce il suo server. Per qualsiasi domanda o richiesta sui tuoi dati scrivi a marianusus8@gmail.com.

**Cosa resta sul tuo dispositivo.** La libreria, le playlist, i preferiti, la cronologia, i mix, le impostazioni e i brani scaricati o importati restano sul telefono o sul computer, a parte quello che è scritto qui sotto per l'account e per Google Drive. Gli accessi a YouTube Music e Spotify che fai dentro LFly restano anch'essi sul dispositivo e servono solo a mostrarti i tuoi contenuti di quei servizi.

**Account LFly (facoltativo).** Se accedi con Google, LFly riceve dal tuo account Google il nome, l'indirizzo email e la foto del profilo, tramite Firebase Authentication di Google. Servono per la chat con gli amici. Su Google Cloud Firestore sono salvati:
- **I messaggi e i brani che invii**: li possono leggere solo tu e l'amico con cui parli, perché sono cifrati da dispositivo a dispositivo. Fanno eccezione i messaggi scritti prima dell'arrivo della cifratura e quelli mandati quando l'app non trova le chiavi dell'amico, per esempio perché usa ancora una versione di LFly senza cifratura.
- **Il profilo**: nome, foto, nome utente, biografia e codice amico. Lo può aprire chi ha un account LFly, per esempio con il tuo codice amico o nome utente.
- **Quello che mostri agli amici**: la nota, i momenti, se sei online, il brano in ascolto, i brani più ascoltati e l'elenco amici. Lo vedono solo i tuoi amici, cioè chi ha una chat con te, e puoi spegnerlo quando vuoi. All'inizio è acceso solo «se sei online» e, sul computer, anche il brano in ascolto.
- **I brani più ascoltati e le ore di ascolto**: il telefono li salva anche se non li mostri agli amici, per farti vedere lo stesso profilo sul computer. In quel caso nell'app li vedi solo tu.

Tutto questo, tranne i messaggi cifrati, è tecnicamente visibile a chi gestisce il server di LFly.

**Copia su Google Drive (facoltativa).** È separata dall'account LFly e la attivi tu: LFly salva una copia della tua libreria nella cartella nascosta dell'app sul *tuo* Google Drive (permesso `drive.appdata`). LFly non vede gli altri file del tuo Drive.

**Cosa LFly non fa.** Niente pubblicità, nessun tracciamento, nessuna vendita o cessione di dati a terzi.

**Conteggio delle installazioni.** Per sapere quante copie di LFly sono in uso, l'app invia a Google Cloud Firestore, al massimo ogni 12 ore e a ogni nuova versione, un codice casuale creato dall'app, la versione, se è telefono o computer e l'orario dell'invio. Non invia nome, account, né cosa ascolti.

**Servizi esterni.** Per cercare e riprodurre la musica LFly contatta servizi come YouTube Music, i fornitori di testi e i server dei brani; se traduci un testo, le sue righe vanno a Google Traduttore; se colleghi Discord, riceve il brano che ascolti. Ricevono le richieste necessarie (per esempio cosa cerchi), come accade usando quei servizi direttamente; si applicano le loro informative.

**Base giuridica e conservazione.** I dati dell'account sono trattati solo per darti le funzioni che scegli di usare (chat e backup), cioè per eseguire il servizio che chiedi (art. 6.1.b GDPR). Restano finché usi l'account: quando lo elimini, il profilo e i messaggi che hai inviato vengono cancellati dal server.

**Minori.** LFly non è pensata per chi ha meno di 14 anni: sotto quell'età l'account LFly va usato solo con il consenso di un genitore.

**Dove sono i dati.** I dati dell'account sono sui server di Google (Firebase), che può trattarli anche fuori dall'Unione Europea secondo le sue condizioni: https://firebase.google.com/support/privacy

**I tuoi diritti.** Puoi chiedere di vedere, correggere o cancellare i tuoi dati, di riceverne una copia, di limitarne l'uso o di opporti: scrivi a marianusus8@gmail.com. La risposta arriva entro un mese. Puoi anche rivolgerti al Garante per la protezione dei dati personali (www.garanteprivacy.it).

**Sicurezza.** I dati viaggiano cifrati (HTTPS). Le regole del server aprono una conversazione solo ai suoi due partecipanti; profili e codici amico si leggono solo uno alla volta e non si possono elencare.

**Nessuna garanzia.** LFly è software libero distribuito sotto licenza GPL-3.0, gratuito e "così com'è", senza garanzie di alcun tipo, nei limiti consentiti dalla legge.

**Cancellare i dati.** Per cancellare l'account LFly vai in Impostazioni › Account › Account LFly › Elimina account. Spariscono dal server il profilo, il codice amico, la nota, i momenti, i brani più ascoltati, le chiavi di cifratura dei tuoi dispositivi, i messaggi che hai inviato e l'accesso a LFly con Google; i messaggi che gli amici hanno mandato a te restano a loro. Il pulsante non c'è in LFly 1.10.2.6 per Android, in LFly 0.3.0 per computer e nelle versioni precedenti: cosa fare in quel caso, e l'elenco completo, sono su https://lfly-c6a50.web.app/elimina-account. Uscire dall'account o disinstallare LFly non cancella i dati dal server. Il backup su Drive si cancella da Google Drive › Impostazioni › Gestisci app. Per qualsiasi domanda sui tuoi dati scrivi a marianusus8@gmail.com. Per i problemi dell'app c'è anche https://github.com/Marianusus/LFly/issues: è una pagina pubblica, quindi non scriverci dati personali.

## English

LFly is a free, open-source music player for Android and computers. This page explains which data it uses and why.

**Who manages the data.** LFly Project (Progetto LFly), an independent project that makes the app and runs its server. For any question or request about your data write to marianusus8@gmail.com.

**What stays on your device.** Your library, playlists, favourites, history, mixes, settings and downloaded or imported songs stay on your phone or computer, apart from what is written below about the account and Google Drive. Sign-ins to YouTube Music and Spotify made inside LFly also stay on the device and are only used to show you your own content from those services.

**LFly account (optional).** If you sign in with Google, LFly receives your Google account's name, email address and profile photo through Google's Firebase Authentication. They are used for the friends chat. Google Cloud Firestore stores:
- **The messages and songs you send**: only you and the friend you talk to can read them, because they are encrypted from device to device. The exceptions are messages written before encryption was added and those sent when the app cannot find your friend's keys, for example because they still use a version of LFly without encryption.
- **Your profile**: name, photo, username, bio and friend code. Anyone with an LFly account can open it, for example with your friend code or username.
- **What you show to friends**: your note, your moments, whether you are online, the song you are playing, your most played songs and your friends list. Only your friends see it, that is, people who have a chat with you, and you can turn it off at any time. At first only "whether you are online" is on and, on the computer, also the song you are playing.
- **Your most played songs and listening hours**: the phone saves them even if you do not show them to friends, so that you see the same profile on the computer. In that case only you see them in the app.

All of this, except encrypted messages, is technically visible to whoever runs LFly's server.

**Google Drive copy (optional).** It is separate from the LFly account and you turn it on yourself: LFly keeps a copy of your library in the app's hidden folder on *your* Google Drive (`drive.appdata` permission). LFly cannot see your other Drive files.

**What LFly does not do.** No ads, no tracking, no selling or sharing of data with third parties.

**Install count.** To know how many copies of LFly are in use, the app sends Google Cloud Firestore, at most every 12 hours and on each new version, a random code made by the app, the version, whether it is a phone or a computer, and the time it was sent. It does not send your name, your account or what you listen to.

**Outside services.** To find and play music LFly contacts services such as YouTube Music, lyrics providers and audio servers; if you translate lyrics, their lines go to Google Translate; if you connect Discord, it receives the song you are playing. They receive the requests needed (for example what you search for), as when you use them directly; their own policies apply.

**Legal basis and retention.** Account data is processed only to provide the features you choose to use (chat and backup), i.e. to perform the service you request (GDPR art. 6(1)(b)). It is kept while you use the account: when you delete it, your profile and the messages you sent are deleted from the server.

**Children.** LFly is not meant for children under 14: below that age the LFly account should only be used with a parent's consent.

**Where the data is.** Account data is on Google's servers (Firebase), and Google may also process it outside the European Union under its own terms: https://firebase.google.com/support/privacy

**Your rights.** You can ask to access, correct or delete your data, to receive a copy of it, to restrict its use or to object: write to marianusus8@gmail.com. You will get an answer within one month. You can also lodge a complaint with your data protection authority (in Italy, the Garante per la protezione dei dati personali).

**Security.** Data travels encrypted (HTTPS). The server's rules open a conversation only to its two members; profiles and friend codes can be read one at a time and cannot be listed.

**No warranty.** LFly is free software released under the GPL-3.0 licence, free of charge and "as is", without warranty of any kind, to the extent permitted by law.

**Deleting your data.** To delete the LFly account go to Settings › Account › LFly account › Delete account. Your profile, friend code, note, moments, most played songs, the encryption keys of your devices, the messages you sent and your Google sign-in to LFly are removed from the server; the messages friends sent to you stay with them. The button is not in LFly 1.10.2.6 for Android, in LFly 0.3.0 for computer or in earlier versions: what to do in that case, and the full list, are at https://lfly-c6a50.web.app/delete-account#english. Signing out or uninstalling LFly does not delete the data on the server. The Drive backup can be removed in Google Drive › Settings › Manage apps. For any question about your data write to marianusus8@gmail.com. For problems with the app there is also https://github.com/Marianusus/LFly/issues: it is a public page, so do not write personal data there.
