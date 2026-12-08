using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace LectureCam
{
    /// <summary>
    /// Study notes (offline AI): runs a Gemma 4 model with ai\lcp-ai.exe (llama.cpp), on this PC only.
    /// The ai folder comes with "LCPUltra + Whisper model"; the model itself is a pack downloaded once from Hugging Face.
    /// Page → host:  ai:status?   ai:pack:get:ID   ai:pack:stop   ai:pack:del:ID
    ///               ai:start:JOB:PACK:GPU(1|0)   ai:gen:JOB:MAXTOKENS:B64(system):B64(user)   ai:stop:JOB
    /// Host → page:  ai:status:JSON   ai:pack:prog:ID:PERCENT   ai:pack:check:ID   ai:pack:done:ID   ai:pack:err:ID:MESSAGE
    ///               ai:ready:JOB:gpu:NAME | ai:ready:JOB:cpu   ai:prog:JOB:PERCENT   ai:tok:JOB:B64   ai:done:JOB:TOKENS
    ///               ai:fail:JOB:CODE   ai:err:JOB:MESSAGE
    /// </summary>
    public partial class MainForm
    {
        private sealed class AiPack
        {
            public string Id, File, Name, Size, Sha256; public long Bytes; public double MinRamGb;
            public AiPack(string id, string file, string name, string size, long bytes, string sha, double ram)
            { Id = id; File = file; Name = name; Size = size; Bytes = bytes; Sha256 = sha; MinRamGb = ram; }
        }

        // Google Gemma 4 (Apache 2.0), the official GGUF files from ggml-org (the llama.cpp team); size and SHA-256 from Hugging Face
        private static readonly AiPack[] AiPacks =
        {
            new AiPack("e2b", "gemma-4-E2B-it-Q4_0.gguf", "Light (Gemma 4 E2B)", "2.8 GB", 2841481184L,
                       "8e30dff3ac4c8434c49a7036fa15564bdbb6044e42bf04550bf1a096ad7e6a52", 8),
            new AiPack("e4b", "gemma-4-E4B-it-Q4_0.gguf", "Better (Gemma 4 E4B)", "4.6 GB", 4590807392L,
                       "a555b900214b477d8880e7832e0b8925e139b0159640036b09fe472b6f2097f2", 16),
        };
        private const string AiSource = "https://huggingface.co/ggml-org/";
        private CancellationTokenSource aiDownload;
        private Process aiProc;
        private string aiJob;

        private string AiPacksDir => Path.Combine(dataDir, "ai-packs");
        private string AiPackPath(AiPack k) => Path.Combine(AiPacksDir, k.File);

        /// <summary>The ai folder with lcp-ai.exe (next to the app, as in "LCPUltra + Whisper model"), or null.</summary>
        private static string AiDir()
        {
            string d = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "ai");
            return File.Exists(Path.Combine(d, "lcp-ai.exe")) ? d : null;
        }

        /// <summary>A pack is ready when it has exactly the right size (its SHA-256 was checked when it was downloaded).</summary>
        private bool AiPackReady(AiPack k)
        {
            try { var f = new FileInfo(AiPackPath(k)); return f.Exists && f.Length == k.Bytes; } catch { return false; }
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct MEMORYSTATUSEX
        {
            public uint dwLength, dwMemoryLoad;
            public ulong ullTotalPhys, ullAvailPhys, ullTotalPageFile, ullAvailPageFile, ullTotalVirtual, ullAvailVirtual, ullAvailExtendedVirtual;
        }
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX m);

        /// <summary>This PC's memory (RAM) in GB, or 0 if unknown.</summary>
        private static double RamGb()
        {
            var m = new MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf(typeof(MEMORYSTATUSEX)) };
            return GlobalMemoryStatusEx(ref m) ? m.ullTotalPhys / 1073741824.0 : 0;
        }

        private void SendAiStatus()
        {
            var packs = AiPacks.Select(k => "{\"id\":" + Json(k.Id) + ",\"name\":" + Json(k.Name) + ",\"size\":" + Json(k.Size) +
                                            ",\"ready\":" + (AiPackReady(k) ? "true" : "false") + ",\"ram\":" + k.MinRamGb.ToString(System.Globalization.CultureInfo.InvariantCulture) +
                                            ",\"partial\":" + (File.Exists(AiPackPath(k) + ".part") ? "true" : "false") + "}");
            SttPost("ai:status:{\"available\":" + (AiDir() != null ? "true" : "false") +
                    ",\"ram\":" + Math.Round(RamGb(), 1).ToString(System.Globalization.CultureInfo.InvariantCulture) +
                    ",\"downloading\":" + (aiDownload != null ? "true" : "false") +
                    ",\"packs\":[" + string.Join(",", packs) + "]}");
        }

        private void OnAiMessage(string msg)
        {
            string[] p = msg.Split(':');
            if (msg == "ai:status?") { SendAiStatus(); return; }
            if (p.Length >= 3 && p[1] == "pack")
            {
                AiPack k = p.Length > 3 ? AiPacks.FirstOrDefault(x => x.Id == p[3]) : null;
                if (p[2] == "get" && k != null) DownloadAiPack(k);
                else if (p[2] == "stop") aiDownload?.Cancel();
                else if (p[2] == "del" && k != null)
                {
                    StopAi();
                    try { File.Delete(AiPackPath(k)); } catch { }
                    try { File.Delete(AiPackPath(k) + ".part"); } catch { }
                    SendAiStatus();
                }
                return;
            }
            if (p.Length >= 5 && p[1] == "start") { StartAi(p[2], AiPacks.FirstOrDefault(x => x.Id == p[3]), p[4] == "1"); return; }
            if (p.Length >= 6 && p[1] == "gen")
            {
                if (aiProc == null || aiJob != p[2] || aiProc.HasExited) { SttPost("ai:err:" + p[2] + ":The study notes stopped. Try again."); return; }
                try { AiSend(aiProc, "G " + p[3] + " " + p[4] + " " + p[5]); }
                catch (Exception e) { SttPost("ai:err:" + p[2] + ":" + e.Message); }
                return;
            }
            if (p.Length >= 3 && p[1] == "stop" && p[2] == aiJob) StopAi();
        }

        private void StopAi()
        {
            var pr = aiProc;
            aiProc = null;
            aiJob = null;
            if (pr == null) return;
            try { if (!pr.HasExited) { AiSend(pr, "Q"); if (!pr.WaitForExit(1500)) pr.Kill(); } } catch { }
        }

        /// <summary>One line to lcp-ai.exe as plain ASCII bytes (the text itself is base64), never with a byte-order mark.</summary>
        private static void AiSend(Process pr, string line)
        {
            byte[] b = Encoding.ASCII.GetBytes(line + "\n");
            var s = pr.StandardInput.BaseStream;
            s.Write(b, 0, b.Length);
            s.Flush();
        }

        /// <summary>Starts lcp-ai.exe with the pack; on the graphics card first (if asked), then the processor if that fails.</summary>
        private void StartAi(string job, AiPack k, bool gpu)
        {
            StopAi();
            string dir = AiDir();
            if (dir == null) { SttPost("ai:err:" + job + ":Study notes come with “LCPUltra + Whisper model”. Download that version of the app."); return; }
            if (k == null || !AiPackReady(k)) { SttPost("ai:err:" + job + ":The AI model isn't downloaded yet."); return; }
            new Thread(() =>
            {
                string vk = Path.Combine(dir, "gpu", "ggml-vulkan.dll");
                bool tryGpu = gpu && File.Exists(vk);
                for (int attempt = 0; attempt < 2; attempt++)
                {
                    bool useGpu = tryGpu && attempt == 0;
                    if (attempt == 1 && !tryGpu) break;
                    int threads = Math.Max(1, Math.Min(8, Environment.ProcessorCount - 1));
                    var psi = new ProcessStartInfo(Path.Combine(dir, "lcp-ai.exe"),
                        "-m \"" + ShortPath(AiPackPath(k)) + "\" -t " + threads + " -c 8192" + (useGpu ? "" : " -ng"))
                    {
                        WorkingDirectory = dir, UseShellExecute = false, CreateNoWindow = true,
                        RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
                        StandardOutputEncoding = Encoding.ASCII, StandardErrorEncoding = Encoding.UTF8,
                    };
                    psi.EnvironmentVariables.Remove("GGML_BACKEND_PATH");
                    if (useGpu) psi.EnvironmentVariables["GGML_BACKEND_PATH"] = vk;   // the graphics card part loads only for this run
                    Process pr;
                    try { pr = Process.Start(psi); }
                    catch (Exception e) { SttPost("ai:err:" + job + ":" + e.Message); return; }
                    try { pr.PriorityClass = ProcessPriorityClass.BelowNormal; } catch { }
                    pr.ErrorDataReceived += (s, e) => { };   // its log isn't needed, but must be read
                    pr.BeginErrorReadLine();
                    string first = pr.StandardOutput.ReadLine();
                    if (first == null || !first.StartsWith("R "))
                    {
                        try { if (!pr.HasExited) pr.Kill(); } catch { }
                        if (useGpu) continue;   // the processor, the second time
                        SttPost("ai:err:" + job + ":" + (first != null && first.StartsWith("E ") ? first.Substring(2) : "The AI couldn't start.") +
                                " Close other programs, then try again.");
                        return;
                    }
                    aiProc = pr;
                    aiJob = job;
                    SttPost("ai:ready:" + job + ":" + first.Substring(2) + (attempt == 1 ? ":fallback" : ""));
                    string line;
                    while ((line = pr.StandardOutput.ReadLine()) != null)
                    {
                        if (line.StartsWith("T ")) SttPost("ai:tok:" + job + ":" + line.Substring(2));
                        else if (line.StartsWith("P ")) SttPost("ai:prog:" + job + ":" + line.Substring(2));
                        else if (line.StartsWith("D ")) SttPost("ai:done:" + job + ":" + line.Substring(2));
                        else if (line.StartsWith("E ")) SttPost("ai:fail:" + job + ":" + line.Substring(2));
                    }
                    if (aiProc == pr) { aiProc = null; aiJob = null; SttPost("ai:err:" + job + ":The AI stopped (possibly out of memory). Close other programs, then try again."); }
                    return;
                }
            }) { IsBackground = true, Name = "ai" }.Start();
        }

        /// <summary>Downloads a pack, carrying on from where an earlier download stopped; checks its size and SHA-256.</summary>
        private void DownloadAiPack(AiPack k)
        {
            if (aiDownload != null) return;
            var cts = aiDownload = new CancellationTokenSource();
            new Thread(() =>
            {
                string part = AiPackPath(k) + ".part";
                bool bad = false;
                try
                {
                    Directory.CreateDirectory(AiPacksDir);
                    System.Net.ServicePointManager.SecurityProtocol |= System.Net.SecurityProtocolType.Tls12;
                    long have = File.Exists(part) ? new FileInfo(part).Length : 0;
                    if (have > k.Bytes) { File.Delete(part); have = 0; }
                    string repo = k.File.Replace("-Q4_0.gguf", "-GGUF");   // gemma-4-E2B-it-GGUF
                    using (var http = new HttpClient { Timeout = Timeout.InfiniteTimeSpan })
                    {
                        if (have < k.Bytes)
                        {
                            var req = new HttpRequestMessage(HttpMethod.Get, AiSource + repo + "/resolve/main/" + k.File);
                            if (have > 0) req.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(have, null);
                            using (var res = http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token).Result)
                            {
                                res.EnsureSuccessStatusCode();
                                if (have > 0 && res.StatusCode != System.Net.HttpStatusCode.PartialContent) have = 0;   // the server sent it all again
                                int last = -1;
                                using (var src = res.Content.ReadAsStreamAsync().Result)
                                using (var dst = new FileStream(part, have > 0 ? FileMode.Append : FileMode.Create, FileAccess.Write))
                                {
                                    var buf = new byte[1 << 20];
                                    int n;
                                    long got = have;
                                    while ((n = src.Read(buf, 0, buf.Length)) > 0)
                                    {
                                        if (cts.IsCancellationRequested) throw new OperationCanceledException();
                                        if (got + n > k.Bytes) { bad = true; throw new Exception("the file is bigger than expected"); }
                                        dst.Write(buf, 0, n);
                                        got += n;
                                        int pc = (int)(got * 100 / k.Bytes);
                                        if (pc != last) { last = pc; SttPost("ai:pack:prog:" + k.Id + ":" + pc); }
                                    }
                                }
                            }
                        }
                    }
                    if (new FileInfo(part).Length != k.Bytes) throw new Exception("the download stopped early; press Download again to carry on");
                    SttPost("ai:pack:check:" + k.Id);
                    string sha;
                    using (var f = File.OpenRead(part))
                    using (var h = SHA256.Create())
                        sha = BitConverter.ToString(h.ComputeHash(f)).Replace("-", "").ToLowerInvariant();
                    if (sha != k.Sha256) { bad = true; throw new Exception("the file is damaged, so it was removed; download it again"); }
                    if (File.Exists(AiPackPath(k))) File.Delete(AiPackPath(k));
                    File.Move(part, AiPackPath(k));
                    SttPost("ai:pack:done:" + k.Id);
                }
                catch (Exception ex)
                {
                    if (bad) { try { File.Delete(part); } catch { } }   // otherwise kept, so the next download carries on
                    Exception e = ex is AggregateException a && a.InnerException != null ? a.InnerException : ex;
                    SttPost("ai:pack:err:" + k.Id + ":" + (cts.IsCancellationRequested || e is OperationCanceledException ? "stopped" : e.Message));
                }
                finally { aiDownload = null; SendAiStatus(); }
            }) { IsBackground = true, Name = "ai-download" }.Start();
        }
    }
}
