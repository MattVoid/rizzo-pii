# Rizzo PII per Android

App Android che anonimizza testi e PDF **sul telefono**, con lo stesso modello e la stessa
logica dell'app desktop (`src/app`). Il testo non lascia mai il dispositivo: la rete serve
solo al primo avvio, per scaricare il modello (ONNX fp32, ~1,2 GB, verificato con sha256).

## Cosa fa

- apre un PDF (con testo selezionabile: le scansioni vanno prima passate in un OCR) oppure
  riceve un PDF o un testo dal menu **Condividi** di un'altra app;
- sostituisce i dati personali con segnaposto coerenti (`[FULLNAME_1]`, `[CF_1]`, ...);
- lascia in chiaro i tipi di dato scelti in **Dati in chiaro** (di default importi, date e ore);
- condivide il risultato come testo o come file `.txt` (per esempio verso l'app Claude).

## Installazione

Scarica `Rizzo-PII-Android-<versione>.apk` dalla pagina Releases (tag `android-v*`),
aprilo dal telefono e consenti l'installazione da questa fonte. Richiede Android 8.0+
e un telefono a 64 bit (arm64); servono circa 1,5 GB liberi.

## Struttura

- `core/` — port Kotlin di `detectors.py`, `onnx_ner.py` e della parte di `app.py` che
  analizza il testo (chunking, fusione modello + regex, segnaposto). Modulo JVM puro.
- `app/` — l'app: interfaccia, download del modello, lettura PDF (PdfBox-Android),
  condivisione. Inferenza con ONNX Runtime Android, tokenizer con DJL (`tokenizers` di HF).
- `parity/` — corpus e script che producono i risultati di riferimento della versione
  desktop. Il workflow `.github/workflows/android.yml` confronta Kotlin e Python sugli
  stessi testi, sia sulla JVM sia su un emulatore Android, prima di pubblicare l'APK.

## Build

```
cd android
gradle :app:assembleRelease          # Gradle 8.10, JDK 17, Android SDK 35
```

Test di parità (serve il modello scaricato e `python android/parity/reference.py ref.json`):

```
PARITY_REF=/percorso/ref.json PARITY_MODEL_DIR=/percorso/modello gradle :core:test
```

## Limiti

- nessun OCR: i PDF scansionati risultano vuoti;
- l'estrazione del testo usa PdfBox invece di PyMuPDF: l'ordine del testo di alcuni PDF
  può differire da quello della versione desktop;
- la sostituzione dei nomi è pseudonimizzazione, non anonimizzazione: il dizionario
  dei segnaposto resta solo in memoria e non viene condiviso.
