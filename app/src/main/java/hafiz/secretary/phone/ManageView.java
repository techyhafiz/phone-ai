package hafiz.secretary.phone;

import android.app.AlertDialog;
import android.graphics.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import static hafiz.secretary.phone.Page.*;

final class ManageView extends LinearLayout {
    static final int DELETE_SIGNATURE=Menu.FIRST;
    static final int VERIFY=65;
    static final int UPLOAD_SIGNATURE=66;
    private static final int MAX_PNG_BYTES=10*1024*1024;
    private final MainActivity a;
    private final LinearLayout entries;
    private final LinearLayout signature;
    private final LinearLayout resume;
    private final LinearLayout drafts;
    private static final int HISTORY_PAGE_SIZE=24;
    private int historyLimit=HISTORY_PAGE_SIZE,loadGeneration;
    private java.util.concurrent.Future<?> historyLoad;
    private record HistoryRow(int number,org.json.JSONObject record) {}
    ManageView(MainActivity host) {
        super(host);
        a = host;
        setOrientation(VERTICAL);
        setVisibility(GONE);
        LinearLayout bar = a.row();
        a.pad(bar,18,4);
        bar.addView(a.text("Manage",26,a.ink,true),a.grow(0,56));
        ImageView menu = a.image(R.drawable.ic_more_vert,a.ink);
        menu.setContentDescription("More options for Secretary");
        signature = a.column();
        a.tap(menu,Color.TRANSPARENT,24,() -> {
            PopupMenu popup = new PopupMenu(a,menu);
            if (signature.getVisibility()==GONE)
                popup.getMenu().add("Change signature").setOnMenuItemClickListener(i -> { chooseSignatureSource(); return true; });
            popup.getMenu().add("Gemini API key").setOnMenuItemClickListener(i -> { keyDialog(null); return true; });
            popup.getMenu().add(Menu.NONE,VERIFY,Menu.NONE,"Verify PDF").setOnMenuItemClickListener(i -> {
                try {
                    a.startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("application/pdf"),VERIFY);
                } catch (android.content.ActivityNotFoundException e) { a.toast("No file picker available"); }
                return true;
            });
            popup.getMenu().add("More settings").setOnMenuItemClickListener(i -> { numbering(); return true; });
            popup.getMenu().add("Name suggestions").setOnMenuItemClickListener(i -> { nameSuggestions(); return true; });
            popup.getMenu().add("Check for updates").setOnMenuItemClickListener(i -> { a.checkForUpdates(); return true; });
            if (SecretaryStore.ink(a).isFile() || SecretaryStore.legacyInk(a).isFile())
                popup.getMenu().add(Menu.NONE,DELETE_SIGNATURE,Menu.NONE,"Delete signature")
                        .setOnMenuItemClickListener(i -> { deleteSignature(); return true; });
            popup.show();
        });
        bar.addView(menu,a.size(48,48));
        addView(bar);
        ScrollView scroll = new ScrollView(a);
        addView(scroll,a.grow(FILL,0));
        LinearLayout panel = a.column();
        a.pad(panel,18,8);
        scroll.addView(panel);
        signature.setBackground(a.shape(a.card,24));
        a.pad(signature,16,16);
        signature.addView(a.text("Signature",19,a.ink,true));
        signature.addView(a.text("सचिव  ·  " + SecretaryStore.SIGNER,15,a.soft,false),a.margin(FILL,WRAP,0,8));
        signature.addView(a.text("Your saved signature will be placed directly on notices when you choose to sign.",14,a.soft,false),a.margin(FILL,WRAP,0,6));
        LinearLayout signActions = a.row();
        LinearLayout drawBtn = a.button(0,"Draw signature",a.high,a.primary,this::drawSignature);
        LinearLayout uploadBtn = a.button(0,"Upload PNG",a.high,a.primary,this::pickSignaturePng);
        LinearLayout.LayoutParams dlp = a.grow(0,48);
        dlp.setMargins(0,0,a.dp(4),0);
        LinearLayout.LayoutParams ulp = a.grow(0,48);
        ulp.setMargins(a.dp(4),0,0,0);
        signActions.addView(drawBtn,dlp);
        signActions.addView(uploadBtn,ulp);
        signature.addView(signActions,a.margin(FILL,WRAP,0,4));
        panel.addView(signature);
        panel.addView(a.text("Drafts",20,a.ink,true),a.size(FILL,48));
        resume = a.button(R.drawable.ic_call,"Continue draft",BLUE,WHITE,a::callSecretary);
        resume.setVisibility(GONE);
        panel.addView(resume,a.margin(FILL,52,0,5));
        drafts=a.column();
        panel.addView(drafts);
        panel.addView(a.button(0,"New notice",a.high,a.primary,() -> switchDraft(null,null)),a.margin(FILL,48,0,10));
        panel.addView(a.text("Saved notices",20,a.ink,true),a.size(FILL,64));
        entries = a.column();
        panel.addView(entries);
    }

    private void nameSuggestions() {
        boolean on=NameVocabulary.enabled(a);
        new AlertDialog.Builder(a)
                .setTitle(on?"Turn off name suggestions?":"Remember confirmed names?")
                .setMessage(on
                        ?"Turning this off deletes the saved suggestions. Names in drafts and saved notices stay unchanged."
                        :"Keep up to 96 spellings you confirm, encrypted on this phone. When a name sounds similar, Secretary can offer a spelling on screen. Displayed options may be part of your Gemini call. No audio is saved.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton(on?"Turn off and delete":"Turn on",(dialog,which) -> {
                    NameVocabulary.setEnabled(a,!on);
                    a.toast(on?"Saved suggestions removed":"Name suggestions enabled");
                }).show();
    }
    void refresh() {
        signature.setVisibility(SecretaryStore.ink(a).isFile() || SecretaryStore.legacyInk(a).isFile() ? GONE : VISIBLE);
        if (historyLoad!=null) historyLoad.cancel(true);
        int request=++loadGeneration, limit=historyLimit;
        android.content.Context app=a.getApplicationContext();
        if (entries.getChildCount()==0) entries.addView(a.text("Loading saved notices…",16,a.soft,false));
        historyLoad=SecretaryStore.STORAGE_READ.submit(() -> {
            try {
                String active=SecretaryStore.draft(app);
                boolean unreadable=active.isEmpty() && SecretaryStore.prefs(app).contains("privateDraft");
                var parked=SecretaryStore.parked(app);
                var numbers=SecretaryStore.numbers(app);
                var rows=new java.util.ArrayList<HistoryRow>();
                for (int i=0;i<Math.min(numbers.size(),limit);i++) {
                    if (Thread.currentThread().isInterrupted()) return;
                    int number=numbers.get(i);
                    rows.add(new HistoryRow(number,SecretaryStore.record(app,number)));
                }
                a.runOnUiThread(() -> {
                    if (a.isDestroyed() || request!=loadGeneration) return;
                    showHistory(active,unreadable,parked,rows,numbers.size()>limit);
                });
            } catch (RuntimeException e) {
                android.util.Log.i("SecretaryFlow","history_load_failed type="+e.getClass().getSimpleName());
                a.runOnUiThread(() -> {
                    if (a.isDestroyed() || request!=loadGeneration) return;
                    entries.removeAllViews();
                    entries.addView(a.button(0,"Couldn't load notices · Retry",a.high,a.primary,this::refresh),a.size(FILL,48));
                });
            }
        });
    }
    private void showHistory(String active,boolean unreadable,java.util.List<SecretaryStore.ParkedDraft> parked,
                             java.util.List<HistoryRow> rows,boolean hasMore) {
        boolean hasDraft=!active.isEmpty();
        resume.setVisibility(hasDraft ? VISIBLE : GONE);
        drafts.removeAllViews();
        if (hasDraft) drafts.addView(excerpt(active),a.margin(FILL,WRAP,8,8));
        if (unreadable) drafts.addView(a.text("This phone could not unlock the active draft.",16,a.soft,false));
        for (SecretaryStore.ParkedDraft draft:parked) {
            LinearLayout card=a.column();
            card.setBackground(a.shape(a.card,18));
            a.pad(card,12,10);
            card.addView(excerpt(draft.text),a.size(FILL,WRAP));
            card.addView(a.button(0,"Resume draft",a.high,a.primary,() -> switchDraft(draft.id,null)),a.size(FILL,48));
            drafts.addView(card,a.margin(FILL,WRAP,0,6));
        }
        entries.removeAllViews();
        if (rows.isEmpty()) {
            entries.addView(a.text("Your saved PDFs will appear here.",16,a.soft,false));
            if (!hasDraft && !unreadable)
                entries.addView(a.button(R.drawable.ic_call,"Call Secretary",BLUE,WHITE,a::callSecretary),a.margin(FILL,52,0,16));
        }
        for (HistoryRow row:rows) {
            int n=row.number;
            org.json.JSONObject record=row.record;
            if (!record.has("text")) {
                entries.addView(a.text("Notice · Unable to unlock notice",16,a.soft,false));
                continue;
            }
            LinearLayout item = a.column();
            a.pad(item,16,15);
            LinearLayout heading=a.row();
            String ref=record.optString("reference","").trim();
            heading.addView(a.text((ref.isEmpty() ? "Notice" : ref) + "    ·    " + record.optString("date"),14,a.primary,true),a.grow(0,WRAP));
            boolean signed=record.optBoolean("signed");
            boolean dark=(getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    ==android.content.res.Configuration.UI_MODE_NIGHT_YES;
            TextView badge=a.center(signed ? "Signed" : "Unsigned",13,
                    signed ? (dark ? 0xffa2efc3 : 0xff125632) : a.soft,true);
            a.pad(badge,10,6);
            badge.setBackground(a.shape(signed ? (dark ? 0xff174532 : 0xffd9f5e4) : a.high,16));
            heading.addView(badge,a.margin(WRAP,WRAP,2,0));
            item.addView(heading);
            TextView excerpt = a.text(record.optString("text").replaceAll("\\s+"," "),17,a.ink,false);
            excerpt.setMaxLines(3);
            excerpt.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(excerpt,a.margin(FILL,WRAP,0,10));
            item.addView(a.button(0,"Open PDF",a.high,a.primary,() -> SecretaryStore.open(a,n,false)),a.size(FILL,48));
            item.addView(a.button(0,"Use as new draft",a.high,a.primary,() -> switchDraft(null,n)),a.margin(FILL,48,0,6));
            item.setBackground(a.shape(a.card,20));
            entries.addView(item,a.margin(FILL,WRAP,0,6));
        }
        if (hasMore) entries.addView(a.button(0,"More saved notices",a.high,a.primary,() -> {
            historyLimit+=HISTORY_PAGE_SIZE;
            refresh();
        }),a.size(FILL,48));
    }
    private TextView excerpt(String text) {
        TextView value=a.text(text.replaceAll("\\s+"," "),16,a.ink,false);
        value.setMaxLines(2);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return value;
    }
    private void switchDraft(String id,Integer notice) {
        if (SecretaryCallService.ongoing()) {
            a.toast("End the Secretary call before switching drafts");
            return;
        }
        if (PhoneService.current()!=null) {
            a.toast("Finish the phone call first");
            return;
        }
        if (!SecretaryStore.switchDraft(a,id,notice)) {
            a.toast("Could not switch drafts. The current draft was kept.");
            return;
        }
        refresh();
        a.callSecretary();
    }

    void verify(android.net.Uri uri) {
        a.toast("Checking on this phone…");
        SecretaryStore.STORAGE_READ.execute(() -> {
            String title, message;
            try (java.io.InputStream stream=a.getContentResolver().openInputStream(uri)) {
                if (stream==null) throw new IOException();
                int n=SecretaryStore.verify(a,stream);
                if (n>0) {
                    org.json.JSONObject rec=SecretaryStore.record(a,n);
                    String ref=rec.optString("reference","").trim();
                    title="Exact match · "+(ref.isEmpty() ? rec.optString("date") : ref);
                } else title="No matching original";
                message=n>0?"This PDF matches the saved "+(SecretaryStore.signed(a,n)?"signed":"unsigned")
                        +" copy on this phone, byte for byte."
                        :"The PDF may have changed or its original may be missing from this phone.";
            } catch (RuntimeException | IOException e) {
                title="Could not check PDF";
                message="Open the original file and try again.";
            }
            String label=title, detail=message;
            a.runOnUiThread(() -> {
                if (!a.isDestroyed() && !a.isFinishing()) new AlertDialog.Builder(a).setTitle(label)
                        .setMessage(detail).setPositiveButton("OK",null).show();
            });
        });
    }

    private void numbering() {
        LinearLayout wrap=a.row();
        a.pad(wrap,22,6);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.addView(a.text("Digital/",22,a.ink,true));
        EditText field=new EditText(a);
        field.setContentDescription("Next notice number");
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setText(String.valueOf(SecretaryStore.next(a)));
        field.setSelectAllOnFocus(true);
        wrap.addView(field,a.grow(0,56));
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("More settings")
                .setMessage("Next notice number\nOnly new notices will use this sequence. Saved notices stay unchanged.")
                .setView(wrap).setNegativeButton("Cancel",null).setPositiveButton("Save",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int n=0;
            try { n=Integer.parseInt(field.getText().toString().trim()); } catch (NumberFormatException ignored) {}
            if (!SecretaryStore.setNext(a,n)) {
                field.setError("Use an available number above "+SecretaryStore.last(a)+" with up to 8 digits");
                return;
            }
            dialog.dismiss();
            a.toast("Next notice · Digital/"+n);
        });
    }

    void keyDialog(Runnable after) {
        boolean exists = SecretaryStore.hasKey(a);
        EditText field = new EditText(a);
        field.setHint(exists ? "Enter replacement key" : "Paste Gemini API key");
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setSaveEnabled(false);
        field.setSingleLine(true);
        LinearLayout wrap = a.column();
        a.pad(wrap,22,4);
        wrap.addView(field);
        AlertDialog.Builder builder = new AlertDialog.Builder(a).setTitle("Gemini API key")
                .setMessage("Secretary sends call audio, captured photos and requested notice text to Google Gemini. The key is encrypted on this phone.")
                .setView(wrap).setNegativeButton("Cancel",null).setPositiveButton("Save",null);
        if (exists) builder.setNeutralButton("Remove",(d,w) ->
                new AlertDialog.Builder(a).setTitle("Remove the Gemini key?")
                        .setMessage("Secretary will need a key to make calls. Your notices and signature will stay on this phone.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Remove",(confirm,which) -> {
                            SecretaryStore.prefs(a).edit().remove("sealed").remove("iv").apply();
                            a.toast("Key removed");
                        }).show());
        AlertDialog dialog = builder.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String key = field.getText().toString().trim();
            if (!key.matches("[a-zA-Z0-9_.-]{20,}")) { field.setError("Check the key"); return; }
            try { SecretaryStore.setKey(a,key); }
            catch (Exception e) { a.toast("Could not encrypt the key on this device"); return; }
            field.setText("");
            dialog.dismiss();
            if (after != null) after.run(); else a.toast("Key saved on this phone");
        });
    }

    private void deleteSignature() {
        AlertDialog dialog=new AlertDialog.Builder(a)
                .setTitle("Delete saved signature?")
                .setMessage("This removes the signature used for new notices. Existing PDFs and their signatures will stay unchanged. You can draw a new signature in Manage.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Delete",(d,which) -> {
                    if (SecretaryStore.deleteInk(a)) {
                        refresh();
                        a.toast("Signature deleted");
                    } else a.toast("Could not delete the signature. Try again.");
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(a.danger);
    }

    private void chooseSignatureSource() {
        new AlertDialog.Builder(a)
                .setTitle("Change signature")
                .setItems(new String[]{"Draw signature", "Upload PNG signature"}, (dialog, which) -> {
                    if (which == 0) drawSignature();
                    else pickSignaturePng();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // Open system file picker restricted to PNG images via Storage Access Framework.
    // Source: https://developer.android.com/training/data-storage/shared/documents-files#open-file
    void pickSignaturePng() {
        try {
            a.startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    .setType("image/png"), UPLOAD_SIGNATURE);
        } catch (android.content.ActivityNotFoundException e) {
            a.toast("No file picker available");
        }
    }

    void importSignaturePng(android.net.Uri uri) {
        a.toast("Loading PNG signature…");
        SecretaryStore.STORAGE_IO.execute(() -> {
            Bitmap processed = null;
            String error = null;
            try (java.io.InputStream in = a.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open file");
                java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) != -1; ) {
                    total += n;
                    if (total > MAX_PNG_BYTES) throw new IOException("PNG file is too large (max 10 MB)");
                    raw.write(buf, 0, n);
                }
                byte[] bytes = raw.toByteArray();
                if (bytes.length < 8
                        || (bytes[0] & 0xff) != 0x89 || bytes[1] != 0x50 || bytes[2] != 0x4E || bytes[3] != 0x47
                        || bytes[4] != 0x0D || bytes[5] != 0x0A || bytes[6] != 0x1A || bytes[7] != 0x0A) {
                    throw new IOException("Please select a valid PNG file");
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                if (opts.outWidth <= 0 || opts.outHeight <= 0) throw new IOException("Invalid PNG image");
                opts.inSampleSize = 1;
                while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1200) opts.inSampleSize *= 2;
                opts.inJustDecodeBounds = false;
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                if (decoded == null) throw new IOException("Could not decode PNG image");
                try {
                    processed = SecretaryStore.prepareSignaturePng(decoded);
                } finally {
                    if (processed != decoded) decoded.recycle();
                }
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? "Could not load PNG signature" : e.getMessage();
            }
            Bitmap ready = processed;
            String err = error;
            a.runOnUiThread(() -> {
                if (a.isDestroyed() || a.isFinishing()) {
                    if (ready != null) ready.recycle();
                    return;
                }
                if (ready == null) {
                    a.toast(err);
                    return;
                }
                showPngSignaturePreview(ready);
            });
        });
    }

    private void showPngSignaturePreview(Bitmap processed) {
        LinearLayout wrap = a.column();
        a.pad(wrap, 20, 14);
        LinearLayout sheet = a.column();
        sheet.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable bg = a.shape(WHITE, 16);
        bg.setStroke(a.dp(1), 0xffcbd5e1);
        sheet.setBackground(bg);
        a.pad(sheet, 16, 18);
        ImageView preview = new ImageView(a);
        preview.setImageBitmap(processed);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription("Uploaded PNG signature preview");
        sheet.addView(preview, a.size(FILL, 110));
        sheet.addView(a.center("सचिव", 14, 0xff0f172a, true), a.margin(FILL, WRAP, 0, 4));
        sheet.addView(a.center(SecretaryStore.SIGNER, 13, 0xff334155, false), a.size(FILL, WRAP));
        wrap.addView(sheet, a.size(FILL, WRAP));
        AlertDialog dialog = new AlertDialog.Builder(a)
                .setTitle("Use this PNG signature?")
                .setView(wrap)
                .setNegativeButton("Cancel", (d, w) -> processed.recycle())
                .setPositiveButton("Save", null)
                .create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnCancelListener(d -> processed.recycle());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                SecretaryStore.saveInk(a, processed);
                dialog.dismiss();
                processed.recycle();
                refresh();
                a.toast("Signature saved. Change it from the ⋮ menu.");
            } catch (IOException e) {
                a.toast("Unable to save signature");
            }
        });
    }

    private void drawSignature() {
        InkPad ink = new InkPad();
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Sign in the white area").setView(ink)
                .setPositiveButton("Save",null).setNegativeButton("Cancel",null).setNeutralButton("Clear",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { ink.path.reset(); ink.invalidate(); });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            RectF r = new RectF();
            ink.path.computeBounds(r,true);
            if (r.width() < 15 || r.height() < 4) { a.toast("Draw your signature first"); return; }
            Bitmap image = Bitmap.createBitmap((int)r.width()+24,(int)r.height()+24,Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(image);
            canvas.translate(12-r.left,12-r.top);
            canvas.drawPath(ink.path,ink.pen);
            try {
                SecretaryStore.saveInk(a,image);
                dialog.dismiss();
                refresh();
                a.toast("Signature saved. Change it from the ⋮ menu.");
            }
            catch (IOException e) { a.toast("Unable to save signature"); }
        });
    }

    private final class InkPad extends View {
        final Path path = new Path();
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        InkPad() {
            super(a);
            setMinimumHeight(a.dp(200));
            setBackgroundColor(WHITE);
            pen.setColor(0xff182f67);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            pen.setStrokeWidth(a.dp(3));
        }
        @Override protected void onDraw(Canvas canvas) { canvas.drawPath(path,pen); }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = Math.max(0,Math.min(getWidth(),e.getX())), y = Math.max(0,Math.min(getHeight(),e.getY()));
            if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
                path.moveTo(x,y);
            } else if (e.getActionMasked()==MotionEvent.ACTION_MOVE || e.getActionMasked()==MotionEvent.ACTION_UP) path.lineTo(x,y);
            if (e.getActionMasked()==MotionEvent.ACTION_UP) performClick();
            invalidate();
            return true;
        }
        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
