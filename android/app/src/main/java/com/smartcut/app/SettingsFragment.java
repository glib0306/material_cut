package com.smartcut.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import com.smartcut.core.Engine;
import com.smartcut.core.Units;
import com.smartcut.data.AppSettings;
import com.smartcut.license.LicenseStatus;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/** Settings: language, display units, license activation (QR photo / image / paste), backup and restore. */
public class SettingsFragment extends BaseFragment {
    private static final int REQ_CAMERA = 51, REQ_PICK = 52, REQ_BACKUP = 53, REQ_RESTORE = 54;

    @Override
    protected void build(LinearLayout page) {
        final Context c = getContext();
        final AppSettings s = repo().getAppSettings();

        LinearLayout gen = Ui.vbox(c, 12);
        gen.addView(Ui.title(c, "General"));
        Ui.labeledSpinner(gen, "Language", Collections.singletonList("English"), 0);
        final Spinner units = Ui.labeledSpinner(gen, "Length units shown in the app (storage and reports stay in mm)",
                Arrays.asList(Units.LENGTH_UNITS), Math.max(0, Arrays.asList(Units.LENGTH_UNITS).indexOf(s.lengthUnit)));
        units.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int pos, long id) {
                String u = Units.LENGTH_UNITS[pos];
                if (!u.equals(s.lengthUnit)) {
                    s.lengthUnit = u;
                    repo().saveAppSettings(s);
                    Ui.toast(c, "Lengths are now shown in " + u + ".");
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> p) {
            }
        });
        final EditText company = Ui.field(gen, "Company name (printed on reports)", s.companyName, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        gen.addView(Ui.outlined(c, "Save company name", v -> {
            AppSettings cur = repo().getAppSettings();
            cur.companyName = Ui.str(company);
            repo().saveAppSettings(cur);
            Ui.toast(c, "Company name saved.");
        }));
        page.addView(Ui.card(c, gen));

        LinearLayout def = Ui.vbox(c, 12);
        def.addView(Ui.title(c, "Defaults for new projects"));
        Fmt f = Fmt.current();
        com.smartcut.core.SolverSettings d = s.defaultSolver;
        def.addView(Ui.text(c, "Method: " + d.cuttingMethod + " · kerf " + f.len(d.kerf) + " · scoring " + f.len(d.scoringAllowance)
                + " · trim " + f.len(d.trim) + " · min. remnant " + f.len(d.minRemnant) + " · rotation " + (d.allowRotation ? "on" : "off")
                + " · remnants first " + (d.preferRemnants ? "on" : "off") + " · time limit " + Units.num(d.timeLimitMs / 1000.0) + " s"));
        def.addView(Ui.small(c, "To change them, set up a project on the Optimize screen and tap \"Make default for new projects\". "
                + "Existing projects keep their own settings."));
        def.addView(Ui.outlined(c, "Reset to factory defaults", v -> Ui.confirm(c, "Reset defaults", "New projects will start with the factory solver settings.", "Reset", () -> {
            AppSettings cur = repo().getAppSettings();
            cur.defaultSolver = new com.smartcut.core.SolverSettings();
            repo().saveAppSettings(cur);
            refresh();
        })));
        page.addView(Ui.card(c, def));

        page.addView(licenseCard());

        LinearLayout data = Ui.vbox(c, 12);
        data.addView(Ui.title(c, "Backup & restore"));
        data.addView(Ui.small(c, "A backup is a copy of the whole database (materials, stock, remnants, projects, plans, history). "
                + "Restoring replaces all current data."));
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
        data.addView(Ui.buttonRow(c,
                Ui.button(c, "Back up…", v -> startActivityForResult(Exporter.createDocumentIntent("smartcut-backup-" + stamp + ".db", "application/octet-stream"), REQ_BACKUP)),
                Ui.outlined(c, "Restore…", v -> Ui.confirm(c, "Restore backup", "All current data will be replaced by the backup. Continue?", "Choose file", () -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_RESTORE);
                }))));
        data.addView(Ui.small(c, "Project export/import (.smartcut.json) is in the Projects screen."));
        page.addView(Ui.card(c, data));

        LinearLayout about = Ui.vbox(c, 12);
        about.addView(Ui.title(c, "About"));
        about.addView(Ui.small(c, "SmartCut – Material Cutting Optimizer (Offline) for Android 1.0.0\n" + Engine.SOLVER_VERSION
                + " · database schema v1\nWorks fully offline: the app has no internet permission."));
        page.addView(Ui.card(c, about));
    }

    private android.view.View licenseCard() {
        final Context c = getContext();
        LinearLayout lic = Ui.vbox(c, 12);
        lic.addView(Ui.title(c, "License"));
        final String mid = LicenseManager.machineId(c);
        android.widget.TextView midText = Ui.text(c, "Machine ID: " + mid);
        midText.setTextSize(17);
        midText.setTextIsSelectable(true);
        lic.addView(midText);
        lic.addView(Ui.outlined(c, "Copy machine ID", v -> {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("SmartCut machine ID", mid));
            Ui.toast(c, "Machine ID copied. Send it to your SmartCut vendor.");
        }));
        LicenseStatus st = LicenseManager.status(c);
        if (st.isValid()) {
            lic.addView(Ui.colored(c, "✔ Activated", Ui.GREEN));
            lic.addView(Ui.text(c, "Type: " + st.type + "\nLicensed to: " + st.licensedTo + "\nValid until: " + st.validUntil));
            lic.addView(Ui.outlined(c, "Remove license", v -> Ui.confirm(c, "Remove license", "Export and printing will be disabled.", "Remove", () -> {
                LicenseManager.remove(c);
                refresh();
            })));
        } else {
            lic.addView(Ui.colored(c, LicenseStatus.NONE.equals(st.state) ? "Not activated" : "✖ " + describe(st), LicenseStatus.NONE.equals(st.state) ? Ui.MUTED : Ui.ERROR));
            lic.addView(Ui.small(c, "Without a license everything works except export (XLSX/DOCX) and printing."));
        }
        lic.addView(Ui.buttonRow(c, Ui.button(c, "Scan license QR", v -> takePhoto()), Ui.outlined(c, "Pick image", v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            startActivityForResult(Intent.createChooser(i, "License QR image"), REQ_PICK);
        })));
        lic.addView(Ui.outlined(c, "Paste license code", v -> pasteToken()));
        return Ui.card(c, lic);
    }

    static String describe(LicenseStatus st) {
        switch (st.state) {
            case LicenseStatus.BAD_SIGNATURE: return "Bad signature: " + st.message;
            case LicenseStatus.WRONG_MACHINE: return "Wrong machine: " + st.message;
            case LicenseStatus.EXPIRED: return "Expired: " + st.message;
            case LicenseStatus.MALFORMED: return "Not a license code: " + st.message;
            default: return st.message;
        }
    }

    private File photoFile() {
        File dir = new File(requireContext().getCacheDir(), "images");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, "license.jpg");
    }

    private void takePhoto() {
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        Uri out = Exporter.cacheUri(requireContext(), photoFile());
        i.putExtra(MediaStore.EXTRA_OUTPUT, out);
        i.setClipData(ClipData.newRawUri("license", out));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (i.resolveActivity(requireContext().getPackageManager()) == null) {
            Ui.message(requireContext(), "No camera app", "No camera app is available. Use \"Pick image\" or paste the license code.");
            return;
        }
        startActivityForResult(i, REQ_CAMERA);
    }

    private void pasteToken() {
        final Activity a = getActivity();
        LinearLayout form = Ui.vbox(a, 16);
        String clip = "";
        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0 && cm.getPrimaryClip().getItemAt(0).getText() != null) {
            String t = cm.getPrimaryClip().getItemAt(0).getText().toString().trim();
            if (t.startsWith("SC1.")) clip = t;
        }
        final EditText token = Ui.field(form, "License code (SC1.…)", clip, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        Ui.form(a, "Paste license code", form, "Activate", () -> {
            activate(Ui.str(token));
            return true;
        });
    }

    private void activate(String token) {
        LicenseStatus st = LicenseManager.activate(requireContext(), token);
        if (st.isValid()) Ui.message(requireContext(), "License activated", st.type + " license for " + st.licensedTo + ", valid until " + st.validUntil + ".");
        else Ui.message(requireContext(), "License not accepted", describe(st));
        refresh();
    }

    private void decodeImage(final Uri uri) {
        final Activity a = getActivity();
        Ui.toast(a, "Reading QR code…");
        app().bg(() -> {
            String text = null;
            String err = null;
            try {
                Bitmap b = QrDecoder.load(a, uri, 1600);
                text = QrDecoder.decode(b);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String t = text, e = err;
            app().ui(() -> {
                if (getContext() == null) return;
                if (t != null) activate(t);
                else Ui.message(a, "No QR code found", (e != null ? e + "\n" : "")
                        + "Hold the camera steady, fill the frame with the QR code and avoid glare, or paste the license code instead.");
            });
        });
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK) return;
        final Activity a = getActivity();
        try {
            if (requestCode == REQ_CAMERA) decodeImage(Exporter.cacheUri(a, photoFile()));
            else if (requestCode == REQ_PICK && data != null && data.getData() != null) decodeImage(data.getData());
            else if (requestCode == REQ_BACKUP && data != null) {
                BackupManager.backup(a, data.getData());
                Ui.toast(a, "Backup saved.");
            } else if (requestCode == REQ_RESTORE && data != null) {
                BackupManager.restore(a, data.getData());
                app().setCurrentProject(null);
                Ui.message(a, "Restored", "The backup was restored.");
                refresh();
            }
        } catch (Exception e) {
            Ui.error(a, e);
        }
    }
}
