package app.morphe.extension.music.patches.askmusic;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.Executors;

@SuppressWarnings("deprecation")
public final class ImagePickerFragment extends Fragment {

    public interface Callback {
        void onPicked(@Nullable Bitmap previewBitmap, @Nullable String base64Jpeg);
    }

    private static final String TAG = "AskMusicImagePickerFrag";
    private static final int REQ_PICK_IMAGE = 4110;
    private static final int MAX_DIM_PX = 1024;

    @Nullable private Callback callback;

    public static void launch(Context context, Callback callback) {
        Activity activity = findActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            callback.onPicked(null, null);
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                FragmentManager fm = activity.getFragmentManager();
                Fragment existing = fm.findFragmentByTag(TAG);
                if (existing != null) {
                    fm.beginTransaction().remove(existing).commitAllowingStateLoss();
                }
                ImagePickerFragment frag = new ImagePickerFragment();
                frag.callback = callback;
                fm.beginTransaction().add(frag, TAG).commitAllowingStateLoss();
            } catch (Exception e) {
                callback.onPicked(null, null);
            }
        });
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRetainInstance(true);
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK_IMAGE);
        } catch (Exception e) {
            deliver(null, null);
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_IMAGE) return;

        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            deliver(null, null);
            return;
        }

        final Uri uri = data.getData();
        final Context appCtx = getActivity() != null ? getActivity().getApplicationContext() : null;
        if (appCtx == null) {
            deliver(null, null);
            return;
        }

        Executors.newSingleThreadExecutor().execute(() -> {
            Bitmap bmp = decodeScaledBitmap(appCtx, uri);
            if (bmp == null) {
                deliver(null, null);
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos);
            String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
            deliver(bmp, b64);
        });
    }

    @Nullable
    private static Bitmap decodeScaledBitmap(Context context, Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(is, null, bounds);
            }
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0) return null;

            int sample = 1;
            while ((w / sample) > MAX_DIM_PX * 2 || (h / sample) > MAX_DIM_PX * 2) {
                sample *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap decoded;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                decoded = BitmapFactory.decodeStream(is, null, opts);
            }
            if (decoded == null) return null;

            int dw = decoded.getWidth();
            int dh = decoded.getHeight();
            if (dw <= MAX_DIM_PX && dh <= MAX_DIM_PX) return decoded;

            float scale = Math.min((float) MAX_DIM_PX / dw, (float) MAX_DIM_PX / dh);
            int nw = Math.max(1, Math.round(dw * scale));
            int nh = Math.max(1, Math.round(dh * scale));
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, nw, nh, true);
            if (scaled != decoded) decoded.recycle();
            return scaled;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void deliver(@Nullable Bitmap bmp, @Nullable String b64) {
        Callback cb = this.callback;
        this.callback = null;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (getFragmentManager() != null) {
                    getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
                }
            } catch (Exception ignored) {}
            if (cb != null) cb.onPicked(bmp, b64);
        });
    }

    @Nullable
    private static Activity findActivity(@Nullable Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
