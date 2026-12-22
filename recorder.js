'use strict';

const api = window.floatRecorder;
const toggle = document.querySelector('#toggle');
const closeButton = document.querySelector('#close');
const label = document.querySelector('#label');

const MB = 1024 * 1024;
let active = null;
let busy = false;

function cleanMessage(err) {
  return String(err?.message ?? err)
    .replace(/^Error invoking remote method '[^']+':\s*(Error:\s*)?/, '');
}

function update(text) {
  toggle.disabled = busy;
  closeButton.disabled = busy || Boolean(active);
  toggle.setAttribute('aria-pressed', String(Boolean(active)));
  label.textContent = text ?? (active ? 'Dừng' : 'Quay');
}

function stop(current) {
  if (current.recorder.state !== 'inactive') current.recorder.stop();
}

async function start() {
  busy = true;
  update('Đang mở');
  let stream;
  let fileOpened = false;

  try {
    const settings = await api.profile();
    stream = await navigator.mediaDevices.getDisplayMedia({
      video: {
        width: { ideal: settings.width },
        height: { ideal: settings.height },
        frameRate: { ideal: settings.fps }
      },
      audio: false
    });

    const track = stream.getVideoTracks()[0];
    if (!track || track.readyState !== 'live') {
      throw new Error('Không lấy được hình ảnh màn hình.');
    }

    const mimeType = ['video/webm;codecs=vp8', 'video/webm']
      .find((type) => MediaRecorder.isTypeSupported(type));
    if (!mimeType) throw new Error('Máy này không hỗ trợ ghi WebM.');

    const recorder = new MediaRecorder(stream, {
      mimeType,
      videoBitsPerSecond: settings.bitrate
    });

    await api.open();
    fileOpened = true;

    const current = {
      recorder,
      queue: Promise.resolve(),
      pendingBytes: 0,
      error: null,
      fps: settings.fps,
      adjusting: false
    };

    recorder.addEventListener('dataavailable', ({ data }) => {
      if (!data.size || current.error) return;
      current.pendingBytes += data.size;

      current.queue = current.queue.then(async () => {
        try {
          if (!current.error) {
            await api.append(await data.arrayBuffer());
          }
        } catch (error) {
          current.error = error;
          stop(current);
        } finally {
          current.pendingBytes = Math.max(0, current.pendingBytes - data.size);
        }
      });

      if (current.pendingBytes > 32 * MB) {
        current.error = new Error('Ổ đĩa không theo kịp tốc độ ghi.');
        stop(current);
      } else if (current.pendingBytes > 4 * MB &&
                 current.fps > 15 && !current.adjusting) {
        current.adjusting = true;
        const next = current.fps > 30 ? 30 : current.fps > 24 ? 24 : 15;
        track.applyConstraints({ frameRate: { max: next } })
          .then(() => { current.fps = next; })
          .catch(() => { current.fps = 15; })
          .finally(() => { current.adjusting = false; });
      }
    });

    recorder.addEventListener('error', (event) => {
      current.error = event.error ?? new Error('Bộ ghi gặp lỗi.');
      stop(current);
    });

    recorder.addEventListener('stop', async () => {
      busy = true;
      update('Đang lưu');
      stream.getTracks().forEach((item) => item.stop());

      try {
        await current.queue;
        if (current.error) throw current.error;
        const destination = await api.finish();
        await api.message(destination);
      } catch (error) {
        await api.discard().catch(() => {});
        await api.message(cleanMessage(error), true).catch(() => {});
      } finally {
        active = null;
        busy = false;
        update();
      }
    }, { once: true });

    track.addEventListener('ended', () => stop(current), { once: true });
    if (track.readyState !== 'live') {
      throw new Error('Chia sẻ màn hình đã kết thúc.');
    }

    recorder.start(500);
    active = current;
    busy = false;
    update();
  } catch (error) {
    stream?.getTracks().forEach((t) => t.stop());
    if (fileOpened) await api.discard().catch(() => {});
    active = null;
    busy = false;
    update();
    await api.message(cleanMessage(error), true).catch(() => {});
  }
}

toggle.addEventListener('click', () => {
  if (busy) return;
  if (!active) {
    void start();
    return;
  }
  busy = true;
  update('Đang lưu');
  stop(active);
});

closeButton.addEventListener('click', () => void api.close());
