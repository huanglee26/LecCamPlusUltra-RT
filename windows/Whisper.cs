using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Threading;
using System.Text;
using System.Text.RegularExpressions;

namespace LectureCam
{
    /// <summary>
    /// Transcripts with the Whisper model (whisper.cpp), offline, in many languages including Filipino and Taglish.
    /// Only in the "LCPUltra + Whisper model" download: its "whisper" folder (next to the app) holds whisper-cli.exe,
    /// its DLLs and a ggml-*.bin model. Without that folder, Windows' own speech recognition is used (Speech.cs).
    /// The languages are offered in the same list with ids "w:CODE".
    /// </summary>
    public partial class MainForm
    {
        private static readonly string[,] WhisperLangs =
        {
            { "tl", "Filipino / Taglish" }, { "en", "English" }, { "auto", "Detect the language" },
            { "es", "Spanish" }, { "zh", "Chinese" }, { "ja", "Japanese" }, { "ko", "Korean" }, { "id", "Indonesian" },
            { "ms", "Malay" }, { "vi", "Vietnamese" }, { "th", "Thai" }, { "hi", "Hindi" }, { "ar", "Arabic" },
            { "fr", "French" }, { "de", "German" }, { "it", "Italian" }, { "pt", "Portuguese" }, { "ru", "Russian" },
        };

        // ---- packs: other model sizes, downloaded once when asked (into this PC's app data) ----
        private sealed class Pack
        {
            public string Id, File, Name, Size; public long MinBytes; public bool English, SpeedUp;
            public Pack(string id, string file, string name, string size, long min, bool en, bool speedUp = false) { Id = id; File = file; Name = name; Size = size; MinBytes = min; English = en; SpeedUp = speedUp; }
        }
        private static readonly Pack[] Packs =
        {
            new Pack("small", null, "Balanced", "built in", 0, false),
            new Pack("base", "ggml-base-q5_1.bin", "Fast", "57 MB", 50000000L, false),
            new Pack("turbo", "ggml-large-v3-turbo-q5_0.bin", "Most accurate", "574 MB", 500000000L, false, true),   // Whisper large-v3-turbo: newer and more accurate than medium
            new Pack("medium", "ggml-medium-q5_0.bin", "Accurate (older)", "514 MB", 400000000L, false, true),
            new Pack("base.en", "ggml-base.en-q5_1.bin", "English only, fast", "57 MB", 50000000L, true),
        };
        private const string PackSource = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";
        private CancellationTokenSource packDownload;

        private string PacksDir => Path.Combine(dataDir, "whisper-packs");
        private string PackPath(Pack k) => k.File == null ? null : Path.Combine(PacksDir, k.File);

        /// <summary>A complete model: big enough and starting with the model's mark ("lmgg").</summary>
        private static bool LooksRight(string path, long min)
        {
            try
            {
                var fi = new FileInfo(path);
                if (!fi.Exists || fi.Length < min) return false;
                using (var f = File.OpenRead(path)) { var b = new byte[4]; return f.Read(b, 0, 4) == 4 && b[0] == 'l' && b[1] == 'm' && b[2] == 'g' && b[3] == 'g'; }
            }
            catch { return false; }
        }

        private bool PackReady(Pack k) => k.File == null || LooksRight(PackPath(k), k.MinBytes);

        private void SendPacks()
        {
            if (WhisperDir() == null) { SttPost("stt:packs:[]"); return; }
            var list = Packs.Select(k => "{\"id\":" + Json(k.Id) + ",\"name\":" + Json(k.Name) + ",\"size\":" + Json(k.Size) +
                                         ",\"ready\":" + (PackReady(k) ? "true" : "false") + ",\"builtin\":" + (k.File == null ? "true" : "false") +
                                         ",\"english\":" + (k.English ? "true" : "false") + "}");
            SttPost("stt:packs:[" + string.Join(",", list) + "]");
        }

        /// <summary>stt:packs?  stt:pack:get:ID  stt:pack:stop:ID  stt:pack:del:ID</summary>
        private bool OnPackMessage(string msg)
        {
            if (msg == "stt:packs?") { SendPacks(); return true; }
            if (!msg.StartsWith("stt:pack:")) return false;
            string[] p = msg.Split(':');
            if (p.Length < 4) return true;
            Pack k = Packs.FirstOrDefault(x => x.Id == p[3]);
            if (k == null || k.File == null) return true;
            if (p[2] == "get") DownloadPack(k);
            else if (p[2] == "stop") packDownload?.Cancel();
            else if (p[2] == "del") { try { File.Delete(PackPath(k)); } catch { } SendPacks(); }
            return true;
        }

        private void DownloadPack(Pack k)
        {
            if (packDownload != null) return;
            var cts = packDownload = new CancellationTokenSource();
            new Thread(() =>
            {
                string part = PackPath(k) + ".part";
                try
                {
                    Directory.CreateDirectory(PacksDir);
                    ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
                    using (var http = new HttpClient { Timeout = TimeSpan.FromHours(3) })
                    using (var res = http.GetAsync(PackSource + k.File, HttpCompletionOption.ResponseHeadersRead, cts.Token).Result)
                    {
                        res.EnsureSuccessStatusCode();
                        long total = res.Content.Headers.ContentLength ?? 0, got = 0;
                        int last = -1;
                        using (var src = res.Content.ReadAsStreamAsync().Result)
                        using (var dst = File.Create(part))
                        {
                            var buf = new byte[1 << 20];
                            int n;
                            while ((n = src.Read(buf, 0, buf.Length)) > 0)
                            {
                                if (cts.IsCancellationRequested) throw new OperationCanceledException();
                                dst.Write(buf, 0, n);
                                got += n;
                                int pc = total > 0 ? (int)(got * 100 / total) : 0;
                                if (pc != last) { last = pc; SttPost("stt:pack:prog:" + k.Id + ":" + pc); }
                            }
                        }
                    }
                    if (!LooksRight(part, k.MinBytes)) throw new Exception("the file is incomplete");
                    if (File.Exists(PackPath(k))) File.Delete(PackPath(k));
                    File.Move(part, PackPath(k));
                    SttPost("stt:pack:done:" + k.Id);
                }
                catch (Exception ex)
                {
                    try { File.Delete(part); } catch { }
                    Exception e = ex is AggregateException a && a.InnerException != null ? a.InnerException : ex;
                    SttPost("stt:pack:err:" + k.Id + ":" + (cts.IsCancellationRequested || e is OperationCanceledException ? "stopped" : e.Message));
                }
                finally { packDownload = null; }
            }) { IsBackground = true, Name = "pack-download" }.Start();
        }

        /// <summary>The model's storage format (2 = Q4_0, the fast one), from its header; -1 if unreadable.</summary>
        private static int ModelFormat(string path)
        {
            try { using (var f = File.OpenRead(path)) { var b = new byte[48]; if (f.Read(b, 0, 48) != 48) return -1; return BitConverter.ToInt32(b, 44) % 1000; } }
            catch { return -1; }
        }

        /// <summary>Once per pack: convert a big pack to Q4_0, which PCs run much faster (lcp-requant.exe).</summary>
        private void SpeedUp(string dir, Pack k, SttJob j)
        {
            string f = PackPath(k), tool = Path.Combine(dir, "lcp-requant.exe");
            if (ModelFormat(f) == 2 || !File.Exists(tool)) return;
            string tmp = f + ".q4";
            var psi = new ProcessStartInfo(tool, "\"" + ShortPath(f) + "\" \"" + Path.Combine(ShortPath(PacksDir), Path.GetFileName(tmp)) + "\"")
            { WorkingDirectory = dir, UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true };
            using (var p = Process.Start(psi))
            {
                string line;
                while ((line = p.StandardOutput.ReadLine()) != null)
                {
                    Match m = ProgLine.Match(line);
                    if (m.Success) SttPost("stt:prog:" + j.Id + ":" + int.Parse(m.Groups[1].Value) / 20);
                    if (j.Cancel) { try { p.Kill(); } catch { } }
                }
                p.WaitForExit();
                if (j.Cancel) { try { File.Delete(tmp); } catch { } return; }
                if (p.ExitCode != 0 || !LooksRight(tmp, k.MinBytes / 2)) { try { File.Delete(tmp); } catch { } return; }   // keep using the original
            }
            File.Delete(f);
            File.Move(tmp, f);
        }

        /// <summary>The folder with whisper-cli.exe and a model, or null.</summary>
        private string WhisperDir()
        {
            foreach (string d in new[] { Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "whisper"), Path.Combine(dataDir, "whisper") })
                if (File.Exists(Path.Combine(d, "whisper-cli.exe")) && WhisperModel(d) != null) return d;
            return null;
        }

        /// <summary>The biggest ggml-*.bin model in the folder (bigger is more accurate).</summary>
        private static string WhisperModel(string dir)
        {
            try
            {
                return Directory.GetFiles(dir, "ggml-*.bin").Where(f => !Path.GetFileName(f).StartsWith("ggml-silero"))
                    .OrderByDescending(f => new FileInfo(f).Length).FirstOrDefault();
            }
            catch { return null; }
        }

        private void AddWhisperLangs(List<string> list)
        {
            if (WhisperDir() == null) return;
            for (int i = 0; i < WhisperLangs.GetLength(0); i++)
                list.Add("{\"id\":" + Json("w:" + WhisperLangs[i, 0]) + ",\"name\":" + Json(WhisperLangs[i, 1]) + ",\"whisper\":true}");
        }

        private static string WhisperLangName(string code)
        {
            for (int i = 0; i < WhisperLangs.GetLength(0); i++) if (WhisperLangs[i, 0] == code) return WhisperLangs[i, 1];
            return code;
        }

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
        private static extern uint GetShortPathName(string longPath, StringBuilder shortPath, uint size);

        /// <summary>The short 8.3 form of a path (whisper-cli reads plain-letter paths only, e.g. a user name with ñ breaks it).</summary>
        private static string ShortPath(string p)
        {
            try { var sb = new StringBuilder(1024); uint n = GetShortPathName(p, sb, 1024); if (n > 0 && n < 1024) return sb.ToString(); } catch { }
            return p;
        }

        private static readonly Regex SegLine = new Regex(@"^\[(\d+):(\d+):(\d+)\.(\d+) --> (\d+):(\d+):(\d+)\.(\d+)\]\s*(.*)$");
        private static readonly Regex ProgLine = new Regex(@"progress\s*=\s*(\d+)%");

        private static long Ms(Match m, int g) =>
            ((long.Parse(m.Groups[g].Value) * 60 + long.Parse(m.Groups[g + 1].Value)) * 60 + long.Parse(m.Groups[g + 2].Value)) * 1000 + long.Parse(m.Groups[g + 3].Value);

        /// <summary>Silence detection model (Silero VAD, MIT licence), in the whisper folder.</summary>
        private const string VadModel = "ggml-silero-v5.1.2.bin";

        /// <summary>
        /// Words to expect as Whisper's prompt: "Glossary: a, b, c." whisper-cli reads its arguments in the PC's own code page,
        /// so only plain letters are kept (accents removed; other scripts left out). At most about 450 characters, well inside
        /// Whisper's limit of 224 prompt pieces, because a longer prompt loses its start (the typed words).
        /// </summary>
        private static string PromptText(string words)
        {
            if (string.IsNullOrWhiteSpace(words)) return "";
            string d = words.Normalize(NormalizationForm.FormD);
            var sb = new StringBuilder();
            foreach (char ch in d)
            {
                if (System.Globalization.CharUnicodeInfo.GetUnicodeCategory(ch) == System.Globalization.UnicodeCategory.NonSpacingMark) continue;
                if (ch < 128 && ch != '"' && ch != '\\' && ch >= ' ') sb.Append(ch);
                else if (ch == '\n' || ch == '\t') sb.Append(", ");
            }
            var list = sb.ToString().Split(',').Select(w => Regex.Replace(w, @"\s+", " ").Trim()).Where(w => w.Length >= 2).Distinct(StringComparer.OrdinalIgnoreCase);
            var text = new StringBuilder("Glossary: ");
            foreach (string w in list) { if (text.Length + w.Length > 450) break; text.Append(w).Append(", "); }
            return text.Length > 10 ? text.ToString().TrimEnd(' ', ',') + "." : "";
        }

        /// <summary>Text that is only a sound label such as [BLANK_AUDIO], (music) or [ Silence ].</summary>
        private static bool OnlyLabel(string t) => Regex.IsMatch(t, @"^\s*([\[\(][^\]\)]*[\]\)]\s*)+$");

        private void RecogniseWhisper(SttJob j)
        {
            string dir = WhisperDir();
            if (dir == null) throw new Exception("The Whisper model isn't here. Download “LCPUltra + Whisper model” and keep its whisper folder next to the app.");
            string[] parts = j.Lang.Split(':');   // "w:LANG" or "w:LANG:PACK"
            string code = parts.Length > 1 ? parts[1] : "auto";
            Pack pack = Packs.FirstOrDefault(x => parts.Length > 2 && x.Id == parts[2]) ?? Packs[0];
            if (!PackReady(pack)) throw new Exception("The " + pack.Name + " pack isn't downloaded. Choose it again under Whisper model to download it, or pick another model.");
            if (pack.English) code = "en";
            if (pack.SpeedUp) SpeedUp(dir, pack, j);
            string model = pack.File == null ? "\"" + Path.GetFileName(WhisperModel(dir)) + "\"" : "\"" + ShortPath(PackPath(pack)) + "\"";
            int threads = Math.Max(1, Math.Min(8, Environment.ProcessorCount - 1));
            string vad = Path.Combine(dir, VadModel), extra = "";
            if (File.Exists(vad)) extra += " --vad -vm \"" + ShortPath(vad) + "\"";   // skip silence: Whisper invents text in long quiet parts
            string prompt = PromptText(j.Words);
            if (prompt.Length > 0) extra += " --prompt \"" + prompt + "\" --carry-initial-prompt";   // names and terms to expect, for the whole recording, not just its first 30 seconds
            string args = "-m " + model + " -f \"" + ShortPath(j.Path) + "\" -l " + code + " -t " + threads + " -bs 1 -bo 1 -sns -pp" + extra;   // one guess per word: much faster, nearly as accurate
            // the graphics card first (the Vulkan part loads only on PCs that can use it); if Whisper stops there, the processor finishes the job
            bool gpuPart = File.Exists(Path.Combine(dir, "gpu", "ggml-vulkan.dll"));
            var run = new CliRun();
            int rc = RunWhisperCli(dir, args, !j.NoGpu, j, run);
            if (j.Cancel) { SttPost("stt:err:" + j.Id + ":cancelled"); return; }
            bool retried = false;
            if (rc != 0 && !j.NoGpu && gpuPart)   // only when the graphics card part was tried
            {
                retried = true;
                var again = new CliRun { PostedEnd = run.PostedEnd };   // lines already sent aren't sent twice
                rc = RunWhisperCli(dir, args, false, j, again);
                if (j.Cancel) { SttPost("stt:err:" + j.Id + ":cancelled"); return; }
                if (rc != 0) run.LastErr = again.LastErr;
            }
            if (rc != 0)
            {
                string why = string.Join(" ", run.LastErr).Trim();
                throw new Exception("Whisper stopped with code " + rc + (why.Length > 0 ? ": " + why : "."));
            }
            string where = retried ? "the graphics card stopped, so the processor finished it"
                : run.GpuUsed ? "on the graphics card" + (run.GpuName != null && !Regex.IsMatch(run.GpuName, @"^Vulkan\d+$") ? " (" + run.GpuName + ")" : "")
                : j.NoGpu ? "on the processor (graphics card turned off in Transcript)"
                : !gpuPart ? "on the processor (this whisper folder has no graphics card part; download LCPUltra + Whisper model v1.5.0 or newer)"
                : "on the processor (no graphics card Whisper can use)";
            SttPost("stt:info:" + j.Id + ":" + where);
            SttPost("stt:done:" + j.Id + ":" + WhisperLangName(code) + ", Whisper" + (pack.File == null ? "" : " " + pack.Name));
        }

        /// <summary>What one whisper-cli run did: which graphics card it used, how far its lines got, its last error lines.</summary>
        private sealed class CliRun
        {
            public bool GpuUsed;
            public string GpuName;
            public long PostedEnd;   // end (ms) of the last line sent to the page
            public Queue<string> LastErr = new Queue<string>();
        }

        // whisper.cpp's log: "whisper_backend_init_gpu: found GPU device 0: NVIDIA GeForce RTX 3060 (type: 1, cnt: 0)", then "...: using Vulkan0 backend"
        private static readonly Regex GpuFound = new Regex(@"found GPU device \d+: (.+?) \(type: \d+, cnt: 0\)");
        private static readonly Regex GpuUsing = new Regex(@"whisper_backend_init_gpu: using (\S+) backend");
        // the card's own name: "ggml_vulkan: 0 = NVIDIA GeForce RTX 3060 (NVIDIA) | uma: 0 | ..." (the line above only says "Vulkan0")
        private static readonly Regex VkName = new Regex(@"ggml_vulkan: 0 = (.+?)(?: \([^()]*\))? \| uma");

        /// <summary>
        /// Runs whisper-cli and sends its lines to the page as they come. Returns its exit code (-1 if it couldn't start).
        /// gpu: the graphics card part (whisper\gpu\ggml-vulkan.dll) is loaded only then, through GGML_BACKEND_PATH; it isn't
        /// next to whisper-cli.exe, so a processor run never touches the graphics driver (safe even if that driver crashes).
        /// </summary>
        private int RunWhisperCli(string dir, string args, bool gpu, SttJob j, CliRun run)
        {
            string vk = Path.Combine(dir, "gpu", "ggml-vulkan.dll");
            gpu = gpu && File.Exists(vk);
            var psi = new ProcessStartInfo(Path.Combine(dir, "whisper-cli.exe"), args + (gpu ? "" : " -ng"))
            {
                WorkingDirectory = dir, UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardOutput = true, RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8,
            };
            psi.EnvironmentVariables.Remove("GGML_BACKEND_PATH");
            if (gpu) psi.EnvironmentVariables["GGML_BACKEND_PATH"] = vk;
            long skipBefore = run.PostedEnd;   // a second run: its lines before this point were already sent
            using (var proc = new Process { StartInfo = psi })
            {
                proc.OutputDataReceived += (s, e) =>
                {
                    if (e.Data == null) return;
                    Match m = SegLine.Match(e.Data.Trim());
                    if (!m.Success) return;
                    string text = m.Groups[9].Value.Replace("\r", " ").Replace("\n", " ").Trim();
                    if (text.Length == 0 || OnlyLabel(text)) return;
                    long st = Ms(m, 1), en = Ms(m, 5);
                    if (en <= skipBefore) return;
                    lock (run) run.PostedEnd = Math.Max(run.PostedEnd, en);
                    SttPost("stt:seg:" + j.Id + ":" + st + ":" + en + ":" + text);
                };
                proc.ErrorDataReceived += (s, e) =>
                {
                    if (e.Data == null) return;
                    Match m = ProgLine.Match(e.Data);
                    if (m.Success) { SttPost("stt:prog:" + j.Id + ":" + Math.Min(99, int.Parse(m.Groups[1].Value))); return; }
                    Match g = GpuFound.Match(e.Data);
                    if (g.Success && run.GpuName == null) run.GpuName = g.Groups[1].Value.Trim();
                    Match v = VkName.Match(e.Data);
                    if (v.Success) run.GpuName = v.Groups[1].Value.Trim();
                    if (GpuUsing.IsMatch(e.Data)) run.GpuUsed = true;
                    lock (run.LastErr) { run.LastErr.Enqueue(e.Data); while (run.LastErr.Count > 6) run.LastErr.Dequeue(); }
                };
                try { proc.Start(); } catch (Exception ex) { lock (run.LastErr) run.LastErr.Enqueue(ex.Message); return -1; }
                try { proc.PriorityClass = ProcessPriorityClass.BelowNormal; } catch { }   // keep the PC (and a recording) smooth
                proc.BeginOutputReadLine();
                proc.BeginErrorReadLine();
                while (!proc.WaitForExit(500))
                    if (j.Cancel) { try { proc.Kill(); } catch { } }
                proc.WaitForExit();
                return proc.ExitCode;
            }
        }
    }
}
