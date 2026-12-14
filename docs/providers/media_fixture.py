"""Local process-start through first decoded frame. Requires FFmpeg with libx264."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory
from threading import Thread
from time import perf_counter_ns


class Fixture(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path.startswith('/redirect/'):
            self.send_response(302)
            self.send_header('Location', self.path.removeprefix('/redirect'))
            self.end_headers()
        else:
            super().do_GET()


def measure(folder):
    def ffmpeg(*args):
        return run(['ffmpeg', '-nostdin', '-loglevel', 'error', *args], cwd=folder,
                   check=True, capture_output=True, timeout=10).stdout

    ffmpeg('-f', 'lavfi', '-i', 'testsrc2=size=320x180:rate=24:duration=2',
           '-c:v', 'libx264', '-threads', '1', '-g', '24', '-movflags', 'faststart', 'film.mp4')
    for fmt, name in [('hls', 'film.m3u8'), ('dash', 'film.mpd')]:
        ffmpeg('-i', 'film.mp4', '-c', 'copy', '-f', fmt, name)
    with ThreadingHTTPServer(('127.0.0.1', 0), partial(Fixture, directory=folder)) as http:
        Thread(target=http.serve_forever, daemon=True).start()
        try:
            for name in ['film.mp4', 'film.m3u8', 'film.mpd']:
                times = []
                for _ in range(22):
                    start = perf_counter_ns()
                    frame = ffmpeg('-i', f'http://127.0.0.1:{http.server_port}/redirect/{name}',
                                   '-frames:v', '1', '-f', 'rawvideo', '-pix_fmt', 'yuv420p', '-')
                    assert len(frame) == 320 * 180 * 3 // 2
                    times.append((perf_counter_ns() - start) / 1e6)
                samples = sorted(times[2:])
                print(name, 'n=20 median %.2f ms p95 %.2f ms' % (samples[9], samples[18]))
        finally:
            http.shutdown()


if __name__ == '__main__':
    with TemporaryDirectory() as tmp:
        measure(Path(tmp))
