using System;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Threading;
using Microsoft.Web.WebView2.Core;

namespace LectureCam
{
    /// <summary>
    /// Translate subtitles, offline. The page does the translating with Transformers.js (Hugging Face, Apache-2.0) and the
    /// M2M-100 418M model (Meta, MIT licence, 100 languages). Both are downloaded once, when asked, into this PC's app data
    /// ("translation pack", about 660 MB), and served to the page from a private address, so nothing goes online afterwards.
    /// Messages: tr:status?  tr:get  tr:stop  tr:del  →  tr:status:ready|missing  tr:prog:PCT  tr:done  tr:err:TEXT
    /// </summary>
    public partial class MainForm
    {
        internal const string PacksHost = "packs.lecturecam.example";
        private const string Engine = "https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.8.1/dist/";
        private const string Model = "https://huggingface.co/Xenova/m2m100_418M/resolve/main/";

        // {source address, file in the pack, smallest believable size}
        private static readonly string[,] TrFiles =
        {
            { Engine + "transformers.min.js", "transformers.min.js", "500000" },
            { Engine + "ort-wasm-simd-threaded.jsep.mjs", "ort-wasm-simd-threaded.jsep.mjs", "20000" },
            { Engine + "ort-wasm-simd-threaded.jsep.wasm", "ort-wasm-simd-threaded.jsep.wasm", "10000000" },
            { Model + "config.json", "models/m2m100_418M/config.json", "500" },
            { Model + "generation_config.json", "models/m2m100_418M/generation_config.json", "50" },
            { Model + "tokenizer_config.json", "models/m2m100_418M/tokenizer_config.json", "500" },
            { Model + "tokenizer.json", "models/m2m100_418M/tokenizer.json", "1000000" },
            { Model + "onnx/encoder_model_quantized.onnx", "models/m2m100_418M/onnx/encoder_model_quantized.onnx", "200000000" },
            { Model + "onnx/decoder_model_merged_quantized.onnx", "models/m2m100_418M/onnx/decoder_model_merged_quantized.onnx", "200000000" },
        };

        private CancellationTokenSource trDownload;
        internal string TrDir => Path.Combine(dataDir, "translate");
        private string TrReadyMark => Path.Combine(TrDir, "ready.txt");

        /// <summary>Serves the pack at https://packs.lecturecam.example/ with the right types (.mjs, .wasm), readable by the page.</summary>
        internal void ServeTranslationPack(CoreWebView2 core)
        {
            Directory.CreateDirectory(TrDir);
            core.AddWebResourceRequestedFilter("https://" + PacksHost + "/*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += (s, e) =>
            {
                Uri u;
                if (!Uri.TryCreate(e.Request.Uri, UriKind.Absolute, out u) || !u.Host.Equals(PacksHost, StringComparison.OrdinalIgnoreCase)) return;
                string rel = Uri.UnescapeDataString(u.AbsolutePath).TrimStart('/').Replace('/', Path.DirectorySeparatorChar);
                string full = Path.GetFullPath(Path.Combine(TrDir, rel));
                const string cors = "Access-Control-Allow-Origin: *\r\nCache-Control: no-store";
                if (!full.StartsWith(Path.GetFullPath(TrDir) + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase) || !File.Exists(full))
                {
                    e.Response = core.Environment.CreateWebResourceResponse(null, 404, "Not Found", cors);
                    return;
                }
                string ext = Path.GetExtension(full).ToLowerInvariant();
                string type = ext == ".js" || ext == ".mjs" ? "text/javascript" : ext == ".wasm" ? "application/wasm" : ext == ".json" ? "application/json" : "application/octet-stream";
                try
                {
                    var f = new FileStream(full, FileMode.Open, FileAccess.Read, FileShare.Read, 1 << 16);
                    e.Response = core.Environment.CreateWebResourceResponse(f, 200, "OK", "Content-Type: " + type + "\r\nContent-Length: " + f.Length + "\r\n" + cors);
                }
                catch { e.Response = core.Environment.CreateWebResourceResponse(null, 500, "Error", cors); }
            };
        }

        private bool TrReady()
        {
            if (!File.Exists(TrReadyMark)) return false;
            for (int i = 0; i < TrFiles.GetLength(0); i++)
            {
                var fi = new FileInfo(Path.Combine(TrDir, TrFiles[i, 1]));
                if (!fi.Exists || fi.Length < long.Parse(TrFiles[i, 2])) return false;
            }
            return true;
        }

        private void OnTranslateMessage(string msg)
        {
            if (msg == "tr:status?") SttPost("tr:status:" + (TrReady() ? "ready" : trDownload != null ? "downloading" : "missing"));
            else if (msg == "tr:get") DownloadTranslation();
            else if (msg == "tr:stop") trDownload?.Cancel();
            else if (msg == "tr:del")
            {
                trDownload?.Cancel();
                try { File.Delete(TrReadyMark); Directory.Delete(TrDir, true); } catch { }
                Directory.CreateDirectory(TrDir);
                SttPost("tr:status:missing");
            }
        }

        private void DownloadTranslation()
        {
            if (trDownload != null) return;
            var cts = trDownload = new CancellationTokenSource();
            new Thread(() =>
            {
                try
                {
                    ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
                    using (var http = new HttpClient { Timeout = TimeSpan.FromHours(3) })
                    {
                        // sizes first, for one progress bar over everything
                        int n = TrFiles.GetLength(0);
                        long[] size = new long[n];
                        long total = 0, done = 0;
                        for (int i = 0; i < n; i++)
                        {
                            string dst = Path.Combine(TrDir, TrFiles[i, 1]);
                            long min = long.Parse(TrFiles[i, 2]);
                            if (File.Exists(dst) && new FileInfo(dst).Length >= min) { size[i] = -new FileInfo(dst).Length; continue; }   // already here
                            using (var req = new HttpRequestMessage(HttpMethod.Head, TrFiles[i, 0]))
                            using (var res = http.SendAsync(req, cts.Token).Result)
                                size[i] = res.IsSuccessStatusCode ? res.Content.Headers.ContentLength ?? min : min;
                        }
                        foreach (long s in size) total += Math.Abs(s);
                        for (int i = 0; i < n; i++) if (size[i] < 0) done += -size[i];
                        int last = -1;
                        for (int i = 0; i < n; i++)
                        {
                            if (size[i] < 0) continue;
                            string dst = Path.Combine(TrDir, TrFiles[i, 1]), part = dst + ".part";
                            Directory.CreateDirectory(Path.GetDirectoryName(dst));
                            using (var res = http.GetAsync(TrFiles[i, 0], HttpCompletionOption.ResponseHeadersRead, cts.Token).Result)
                            {
                                res.EnsureSuccessStatusCode();
                                using (var src = res.Content.ReadAsStreamAsync().Result)
                                using (var o = File.Create(part))
                                {
                                    var buf = new byte[1 << 20];
                                    int r;
                                    while ((r = src.Read(buf, 0, buf.Length)) > 0)
                                    {
                                        if (cts.IsCancellationRequested) throw new OperationCanceledException();
                                        o.Write(buf, 0, r);
                                        done += r;
                                        int pc = total > 0 ? (int)Math.Min(99, done * 100 / total) : 0;
                                        if (pc != last) { last = pc; SttPost("tr:prog:" + pc); }
                                    }
                                }
                            }
                            if (new FileInfo(part).Length < long.Parse(TrFiles[i, 2])) throw new Exception(TrFiles[i, 1] + " is incomplete");
                            if (File.Exists(dst)) File.Delete(dst);
                            File.Move(part, dst);
                        }
                    }
                    File.WriteAllText(TrReadyMark, "Transformers.js 3.8.1 (Apache-2.0) and M2M-100 418M (MIT), downloaded " + DateTime.Now.ToString("yyyy-MM-dd"));
                    SttPost("tr:done");
                }
                catch (Exception ex)
                {
                    Exception e = ex is AggregateException a && a.InnerException != null ? a.InnerException : ex;
                    SttPost("tr:err:" + (cts.IsCancellationRequested || e is OperationCanceledException ? "stopped" : e.Message));
                }
                finally
                {
                    foreach (string p in Directory.Exists(TrDir) ? Directory.GetFiles(TrDir, "*.part", SearchOption.AllDirectories) : new string[0])
                        try { File.Delete(p); } catch { }
                    trDownload = null;
                }
            }) { IsBackground = true, Name = "translation-download" }.Start();
        }
    }
}
