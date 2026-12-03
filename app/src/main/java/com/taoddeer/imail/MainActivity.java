package com.taoddeer.imail;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Giao dien chinh: tao hop thu, doc mail, bat OTP. */
public class MainActivity extends Activity {

    private ImailApi api;
    private EditText etUser;
    private TextView tvEmail, tvStatus, tvOtp;
    private ListView list;
    private final List<ImailApi.Msg> messages = new ArrayList<>();
    private final android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
        @Override
        public int getCount() {
            return messages.size();
        }

        @Override
        public Object getItem(int position) {
            return messages.get(position);
        }

        @Override
        public long getItemId(int position) {
            return messages.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, android.view.ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
            }
            ImailApi.Msg m = messages.get(position);
            TextView t1 = v.findViewById(android.R.id.text1);
            TextView t2 = v.findViewById(android.R.id.text2);
            t1.setText((m.otp.isEmpty() ? "" : "[OTP " + m.otp + "] ") + m.title());
            t2.setText(m.subtitle());
            t2.setTextSize(12f);
            return v;
        }
    };
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String email;
    private volatile boolean waiting = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        api = new ImailApi();
        prefs = getSharedPreferences("imail", MODE_PRIVATE);

        etUser = findViewById(R.id.etUser);
        tvEmail = findViewById(R.id.tvEmail);
        tvStatus = findViewById(R.id.tvStatus);
        tvOtp = findViewById(R.id.tvOtp);
        list = findViewById(R.id.list);

        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> showMessage(messages.get(pos)));

        ((Button) findViewById(R.id.btnCreate)).setOnClickListener(v -> create(false));
        ((Button) findViewById(R.id.btnRandom)).setOnClickListener(v -> create(true));
        ((Button) findViewById(R.id.btnRefresh)).setOnClickListener(v -> load());
        ((Button) findViewById(R.id.btnWait)).setOnClickListener(v -> waitNew());

        email = prefs.getString("email", null);
        if (email != null && !email.isEmpty()) {
            tvEmail.setText(email);
            status("Dang tai hop thu...");
            load();
        } else {
            status("Nhap ten (hoac bam Random) roi bam Tao de co hop thu.");
        }
    }

    // ---------- hanh dong ----------

    private void create(final boolean random) {
        final String user = etUser.getText().toString().trim();
        if (!random && user.isEmpty()) {
            toast("Nhap ten hoac bam Random");
            return;
        }
        status("Dang tao hop thu...");
        pool.execute(() -> {
            try {
                final String e = api.create(random ? null : user);
                ui.post(() -> {
                    email = e;
                    prefs.edit().putString("email", e).apply();
                    tvEmail.setText(e);
                    status("Da tao " + e);
                    load();
                });
            } catch (final Exception ex) {
                fail(ex);
            }
        });
    }

    private void load() {
        if (email == null || email.isEmpty()) {
            toast("Chua co hop thu, bam Tao truoc");
            return;
        }
        final String target = email;
        status("Dang tai mail...");
        pool.execute(() -> {
            try {
                final List<ImailApi.Msg> msgs = api.fetch(target);
                ui.post(() -> render(msgs, "Co " + msgs.size() + " mail trong " + target));
            } catch (final Exception ex) {
                fail(ex);
            }
        });
    }

    private void waitNew() {
        if (waiting || email == null || email.isEmpty()) return;
        waiting = true;
        final String target = email;
        status("Dang cho mail moi (toi da 180s, 5s/lan)...");
        pool.execute(() -> {
            try {
                final Set<Long> seen = new HashSet<>();
                for (ImailApi.Msg m : api.fetch(target)) seen.add(m.id);
                long end = System.currentTimeMillis() + 180_000L;
                while (System.currentTimeMillis() < end) {
                    Thread.sleep(5000);
                    List<ImailApi.Msg> msgs = api.fetch(target);
                    final List<ImailApi.Msg> fresh = new ArrayList<>();
                    for (ImailApi.Msg m : msgs) if (!seen.contains(m.id)) fresh.add(m);
                    if (!fresh.isEmpty()) {
                        ui.post(() -> {
                            render(msgs, "MAIL MOI: " + fresh.get(0).title());
                            ImailApi.Msg n = fresh.get(0);
                            if (!n.otp.isEmpty()) toast("OTP: " + n.otp);
                        });
                        return;
                    }
                }
                ui.post(() -> status("Het 180s, chua co mail moi."));
            } catch (final Exception ex) {
                fail(ex);
            } finally {
                waiting = false;
            }
        });
    }

    // ---------- hien thi ----------

    private void render(List<ImailApi.Msg> msgs, String note) {
        messages.clear();
        messages.addAll(msgs);
        adapter.notifyDataSetChanged();
        status(note);
        String otp = "";
        for (ImailApi.Msg m : msgs) {
            if (!m.otp.isEmpty()) {
                otp = m.otp;
                break;
            }
        }
        tvOtp.setText(otp.isEmpty() ? "OTP: --" : "OTP: " + otp);
        tvOtp.setOnClickListener(v -> {
            if (!tvOtp.getText().toString().equals("OTP: --")) {
                copy(tvOtp.getText().toString().substring(5));
                toast("Da copy OTP");
            }
        });
    }

    private void showMessage(final ImailApi.Msg m) {
        ScrollView sc = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        sc.addView(box);

        if (!m.otp.isEmpty()) {
            TextView otp = new TextView(this);
            otp.setText("OTP: " + m.otp + "   (bam de copy)");
            otp.setTextSize(20f);
            otp.setPadding(0, 0, 0, pad);
            otp.setOnClickListener(v -> {
                copy(m.otp);
                toast("Da copy OTP");
            });
            box.addView(otp);
        }
        for (final String link : m.links) {
            TextView lk = new TextView(this);
            lk.setText(link);
            lk.setTextColor(0xFF0F766E);
            lk.setTextSize(13f);
            lk.setPadding(0, 0, 0, pad / 2);
            lk.setOnClickListener(v -> {
                copy(link);
                toast("Da copy link");
            });
            box.addView(lk);
        }
        TextView body = new TextView(this);
        body.setText(Html.fromHtml(m.content, Html.FROM_HTML_MODE_LEGACY));
        body.setTextSize(13f);
        body.setTextIsSelectable(true);
        box.addView(body);

        new AlertDialog.Builder(this)
                .setTitle(m.title())
                .setView(sc)
                .setPositiveButton("Dong", null)
                .show();
    }

    private void status(String s) {
        tvStatus.setText(s);
    }

    private void fail(final Exception ex) {
        ui.post(() -> status("Loi: " + ex.getMessage()));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("imail", s));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
    }
}