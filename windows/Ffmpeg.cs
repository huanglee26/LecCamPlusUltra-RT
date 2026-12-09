using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net.Http;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using Microsoft.Web.WebView2.Core;

namespace LectureCam
{
    /// <summary>
    /// The ffmpeg engine (Settings › Speed): Compress and Stitch with ffmpeg and the graphics card's H.264 encoder
    /// (NVIDIA, AMD, Intel, or Windows' own), several times faster than the page's own engine.
    /// ffmpeg is an LGPL build (BtbN/FFmpeg-Builds) that GitHub puts in each release as ffmpeg-windows.zip;
    /// it's downloaded once, on request, into the app's data folder. Files are passed as File objects
    /// (postMessageWithAdditionalObjects), so ffmpeg reads them where they are; a file without a path on disk
    /// (the page's own storage) is answered with "nopath", and the page does the job itself.
    ///
    /// Page → host:  ff:hello   ff:get:TEST(0|1)   ff:remove   ff:run:ID:JSON (+ files)   ff:stop:ID
    /// Host → page:  ff:state:JSON   ff:dl:PERCENT   ff:prog:ID:FRACTION   ff:done:ID:JSON   ff:err:ID:MESSAGE
    /// </summary>
    public partial class MainForm
    {
        private string FfDir => Path.Combine(dataDir, "ffmpeg");
        private string FfExe => Path.Combine(FfDir, "ffmpeg.exe");
        private string ffEncoder;                       // the H.264 encoder that works on this PC
        private bool ffBusyGet;
        private readonly Dictionary<string, Process> ffRuns = new Dictionary<string, Process>();
        private static readonly string[] FfEncoders = { "h264_nvenc", "h264_amf", "h264_qsv", "h264_mf", "libopenh264" };

        private void OnFfMessage(string msg, CoreWebView2WebMessageReceivedEventArgs e)
        {
            if (msg == "ff:hello") new Thread(() => FfState(false)) { IsBackground = true }.Start();
            else if (msg.StartsWith("ff:get:")) { if (!ffBusyGet) { bool test = msg.EndsWith("1"); new Thread(() => FfGet(test)) { IsBackground = true }.Start(); } }
            else if (msg == "ff:remove")
            {
                try { if (Directory.Exists(FfDir)) Directory.Delete(FfDir, true); } catch { }
                ffEncoder = null;
                FfState(false);
            }
            else if (msg.StartsWith("ff:stop:"))
            {
                string id = msg.Substring(8);
                lock (ffRuns) if (ffRuns.TryGetValue(id, out Process p)) try { p.Kill(); } catch { }
            }
            else if (msg.StartsWith("ff:run:"))
            {
                string rest = msg.Substring(7);
                int c = rest.IndexOf(':');
                if (c < 0) return;
                string id = rest.Substring(0, c), json = rest.Substring(c + 1);
                var paths = new List<string>();
                try
                {
                    var objs = e.AdditionalObjects;
                    if (objs != null)
                        for (int i = 0; i < objs.Count; i++)
                            paths.Add(objs[i] is CoreWebView2File f ? f.Path : "");
                }
                catch { }
                new Thread(() => FfRun(id, json, paths)) { IsBackground = true }.Start();
            }
        }

        /// <summary>Tells the page whether ffmpeg is here and which encoder it uses (testing the encoders once).</summary>
        private void FfState(bool retest)
        {
            var js = new JavaScriptSerializer();
            bool have = File.Exists(FfExe);
            if (have && (ffEncoder == null || retest)) ffEncoder = FfPickEncoder();
            string ver = "";
            if (have) try { ver = File.ReadAllText(Path.Combine(FfDir, "version.txt")).Trim(); } catch { }
            SttPost("ff:state:" + js.Serialize(new Dictionary<string, object>
            {
                ["installed"] = have, ["encoder"] = have ? (ffEncoder ?? "") : "", ["version"] = ver,
                ["size"] = have ? new FileInfo(FfExe).Length : 0L,
            }));
        }

        /// <summary>The first H.264 encoder that really works here: a tiny test video through each.</summary>
        private string FfPickEncoder()
        {
            foreach (string enc in FfEncoders)
            {
                string pix = enc == "h264_mf" || enc == "h264_qsv" ? "nv12" : "yuv420p";
                var r = FfExec("-hide_banner -loglevel error -f lavfi -i color=c=gray:s=640x360:r=10:d=0.5 -c:v " + enc + " -pix_fmt " + pix + " -f null -", 20000);
                if (r == 0) return enc;
            }
            return null;
        }

        private int FfExec(string args, int timeoutMs)
        {
            try
            {
                using (var p = Process.Start(new ProcessStartInfo(FfExe, args) { CreateNoWindow = true, UseShellExecute = false, RedirectStandardError = true, RedirectStandardOutput = true }))
                {
                    p.ErrorDataReceived += (s, a) => { };
                    p.OutputDataReceived += (s, a) => { };
                    p.BeginErrorReadLine(); p.BeginOutputReadLine();
                    if (!p.WaitForExit(timeoutMs)) { try { p.Kill(); } catch { } return -1; }
                    return p.ExitCode;
                }
            }
            catch { return -1; }
        }

        /// <summary>Downloads ffmpeg-windows.zip from this project's newest release that has it, and unpacks ffmpeg.exe.</summary>
        private void FfGet(bool test)
        {
            ffBusyGet = true;
            string tmp = Path.Combine(Path.GetTempPath(), "LectureCamPlusUltra-ffmpeg.zip");
            try
            {
                var js = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
                string url = null, tag = ""; long size = 0;
                using (var http = UpdHttp(TimeSpan.FromSeconds(30)))
                {
                    var rels = js.DeserializeObject(http.GetStringAsync("https://api.github.com/repos/" + UpdRepo + "/releases?per_page=15").Result) as object[];
                    foreach (object ro in rels ?? new object[0])
                    {
                        var r = Obj(ro);
                        if (r == null || Str(r, "draft") == "True" || (Str(r, "prerelease") == "True" && !test)) continue;
                        if (!(r.TryGetValue("assets", out object ao) && ao is object[] assets)) continue;
                        foreach (object a in assets)
                            if (Str(Obj(a), "name") == "ffmpeg-windows.zip") { url = Str(Obj(a), "browser_download_url"); long.TryParse(Str(Obj(a), "size"), out size); tag = Str(r, "tag_name"); break; }
                        if (url != null) break;
                    }
                }
                if (url == null) throw new Exception("no release has ffmpeg yet");
                using (var http = UpdHttp(Timeout.InfiniteTimeSpan))
                using (var res = http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead).Result)
                {
                    res.EnsureSuccessStatusCode();
                    long total = res.Content.Headers.ContentLength ?? size, got = 0; int last = -1;
                    using (var src = res.Content.ReadAsStreamAsync().Result)
                    using (var dst = new FileStream(tmp, FileMode.Create, FileAccess.Write))
                    {
                        var buf = new byte[1 << 20]; int n;
                        while ((n = src.Read(buf, 0, buf.Length)) > 0)
                        {
                            dst.Write(buf, 0, n); got += n;
                            int pc = total > 0 ? (int)(got * 100 / total) : 0;
                            if (pc != last) { last = pc; SttPost("ff:dl:" + pc); }
                        }
                    }
                }
                Directory.CreateDirectory(FfDir);
                using (var z = ZipFile.OpenRead(tmp))
                    foreach (var en in z.Entries)
                    {
                        string name = Path.GetFileName(en.FullName);
                        if (name.Equals("ffmpeg.exe", StringComparison.OrdinalIgnoreCase) || name.StartsWith("LICENSE", StringComparison.OrdinalIgnoreCase) || name.Equals("version.txt", StringComparison.OrdinalIgnoreCase))
                            en.ExtractToFile(Path.Combine(FfDir, name), true);
                    }
                if (!File.Exists(FfExe)) throw new Exception("ffmpeg.exe wasn't in the download");
                if (!File.Exists(Path.Combine(FfDir, "version.txt"))) File.WriteAllText(Path.Combine(FfDir, "version.txt"), tag);
                ffEncoder = null;
                FfState(true);
            }
            catch (Exception ex) { SttPost("ff:err:get:Couldn't get ffmpeg: " + Inner(ex)); }
            finally { try { File.Delete(tmp); } catch { } ffBusyGet = false; }
        }

        private static string Q(string path) => "\"" + path.Replace("\"", "") + "\"";
        private static string N(double v) => v.ToString("0.###", CultureInfo.InvariantCulture);

        /// <summary>H.264 encoder settings for this PC's encoder, at a bitrate (bits/s); fast = quicker, a little less detail.</summary>
        private string FfVideoArgs(long br, bool fast)
        {
            string rate = " -b:v " + br + " -maxrate " + (br * 3 / 2) + " -bufsize " + (br * 2);
            switch (ffEncoder)
            {
                case "h264_nvenc": return "-c:v h264_nvenc -preset " + (fast ? "p2" : "p5") + " -tune hq -rc vbr" + rate + " -pix_fmt yuv420p";
                case "h264_amf": return "-c:v h264_amf -quality " + (fast ? "speed" : "quality") + " -rc vbr_peak" + rate + " -pix_fmt yuv420p";
                case "h264_qsv": return "-c:v h264_qsv -preset " + (fast ? "faster" : "slower") + rate + " -pix_fmt nv12";
                case "h264_mf": return "-c:v h264_mf -rate_control pc_vbr -scenario archive" + rate + " -pix_fmt nv12";
                default: return "-c:v libopenh264 -rc_mode bitrate" + rate + " -pix_fmt yuv420p";
            }
        }

        /// <summary>
        /// Runs one job. JSON: {kind:"compress"|"stitch", out, cat, dur (s), w, h, fps, br, abr, mono, fast,
        /// copy (stitch: same format everywhere), clips:[{dur, audio}] (stitch)}.
        /// </summary>
        private void FfRun(string id, string json, List<string> paths)
        {
            string part = null;
            try
            {
                if (!File.Exists(FfExe)) { SttPost("ff:err:" + id + ":nopath"); return; }
                if (paths.Count == 0 || paths.Any(p => string.IsNullOrEmpty(p) || !File.Exists(p))) { SttPost("ff:err:" + id + ":nopath"); return; }
                if (ffEncoder == null) ffEncoder = FfPickEncoder();
                var js = new JavaScriptSerializer();
                var o = Obj(js.DeserializeObject(json));
                string kind = Str(o, "kind"), outName = Str(o, "out"), cat = Str(o, "cat");
                double dur = D(o, "dur");
                int w = (int)D(o, "w"), h = (int)D(o, "h"); double fps = D(o, "fps");
                long br = (long)D(o, "br"), abr = (long)D(o, "abr");
                bool mono = Str(o, "mono") == "True", fast = Str(o, "fast") == "True", copy = Str(o, "copy") == "True";
                if (ffEncoder == null && !(kind == "stitch" && copy)) throw new Exception("no H.264 encoder works on this PC");

                string final = FreePath(FolderFor(cat, outName), outName);
                part = final + ".part";
                var a = new StringBuilder("-hide_banner -loglevel error -y -nostats -progress pipe:1 ");
                string audio = abr > 0 ? "-c:a aac -b:a " + abr + (mono ? " -ac 1" : "") : "-an";
                string listFile = null;

                if (kind == "compress")
                {
                    a.Append("-hwaccel auto -i ").Append(Q(paths[0])).Append(" -map 0:v:0? -map 0:a:0? -map_chapters 0 ");
                    var vf = new List<string>();
                    if (w > 0 && h > 0) { vf.Add("scale=" + w + ":" + h + ":flags=bicubic"); vf.Add("setsar=1"); }   // square pixels after rounding the size
                    if (fps > 0) vf.Add("fps=" + N(fps));
                    if (vf.Count > 0) a.Append("-vf ").Append(string.Join(",", vf)).Append(' ');
                    a.Append(FfVideoArgs(br, fast)).Append(' ').Append(audio);
                }
                else if (kind == "stitch" && copy)
                {
                    // the same format everywhere: one after another, as they are (like ffmpeg -c copy)
                    listFile = Path.Combine(Path.GetTempPath(), "lcpu-stitch-" + id + ".txt");
                    File.WriteAllText(listFile, string.Join("\n", paths.Select(p => "file '" + p.Replace("\\", "/").Replace("'", "'\\''") + "'")), new UTF8Encoding(false));
                    a.Append("-f concat -safe 0 -i ").Append(Q(listFile)).Append(" -map 0 -c copy");
                }
                else if (kind == "stitch")
                {
                    // different sizes or formats: each scaled into the frame (with black bars), then joined
                    var clips = (o.TryGetValue("clips", out object co) ? co as object[] : null) ?? new object[0];
                    var f = new StringBuilder();
                    int extra = paths.Count;
                    for (int i = 0; i < paths.Count; i++) a.Append("-i ").Append(Q(paths[i])).Append(' ');
                    for (int i = 0; i < paths.Count; i++)
                    {
                        var c = i < clips.Length ? Obj(clips[i]) : null;
                        bool hasAudio = c != null && Str(c, "audio") == "True";
                        double cd = c != null ? D(c, "dur") : 0;
                        f.Append("[").Append(i).Append(":v:0]scale=").Append(w).Append(':').Append(h).Append(":force_original_aspect_ratio=decrease,pad=")
                         .Append(w).Append(':').Append(h).Append(":(ow-iw)/2:(oh-ih)/2,setsar=1,fps=").Append(N(fps > 0 ? fps : 30)).Append(",format=yuv420p[v").Append(i).Append("];");
                        if (abr > 0)
                        {
                            if (hasAudio) f.Append("[").Append(i).Append(":a:0]aformat=sample_rates=48000:channel_layouts=stereo[a").Append(i).Append("];");
                            else
                            {   // a clip without sound: silence of the same length
                                a.Append("-f lavfi -t ").Append(N(Math.Max(0.1, cd))).Append(" -i anullsrc=r=48000:cl=stereo ");
                                f.Append("[").Append(extra++).Append(":a:0]anull[a").Append(i).Append("];");
                            }
                        }
                    }
                    for (int i = 0; i < paths.Count; i++) f.Append("[v").Append(i).Append(']').Append(abr > 0 ? "[a" + i + "]" : "");
                    f.Append("concat=n=").Append(paths.Count).Append(":v=1:a=").Append(abr > 0 ? 1 : 0).Append("[v]").Append(abr > 0 ? "[a]" : "");
                    a.Append("-filter_complex ").Append(Q(f.ToString())).Append(" -map [v] ").Append(abr > 0 ? "-map [a] " : "");
                    a.Append(FfVideoArgs(br, fast)).Append(' ').Append(audio);
                }
                else throw new Exception("unknown job");
                a.Append(" -movflags +faststart -f mp4 ").Append(Q(part));

                var err = new StringBuilder();
                var psi = new ProcessStartInfo(FfExe, a.ToString()) { CreateNoWindow = true, UseShellExecute = false, RedirectStandardError = true, RedirectStandardOutput = true, StandardOutputEncoding = Encoding.UTF8 };
                using (var p = new Process { StartInfo = psi })
                {
                    p.ErrorDataReceived += (s, ev) => { if (ev.Data != null) lock (err) if (err.Length < 4000) err.AppendLine(ev.Data); };
                    long lastPost = 0;
                    p.OutputDataReceived += (s, ev) =>
                    {
                        if (ev.Data == null || !ev.Data.StartsWith("out_time_us=") || dur <= 0) return;
                        if (long.TryParse(ev.Data.Substring(12), out long us) && Environment.TickCount - lastPost > 400)
                        {
                            lastPost = Environment.TickCount;
                            SttPost("ff:prog:" + id + ":" + N(Math.Min(0.99, us / 1e6 / dur)));
                        }
                    };
                    p.Start();
                    lock (ffRuns) ffRuns[id] = p;
                    p.BeginErrorReadLine(); p.BeginOutputReadLine();
                    p.WaitForExit();
                    lock (ffRuns) ffRuns.Remove(id);
                    if (listFile != null) try { File.Delete(listFile); } catch { }
                    if (p.ExitCode != 0)
                    {
                        string m = err.ToString().Trim();
                        throw new Exception(p.ExitCode == 1 && m.Length == 0 ? "stopped" : "ffmpeg: " + (m.Length > 300 ? m.Substring(m.Length - 300) : m));
                    }
                }
                File.Move(part, final);
                part = null;
                string rel = final.Substring(Path.GetFullPath(MainFolder).TrimEnd('\\').Length + 1).Replace('\\', '/');
                SttPost("ff:done:" + id + ":" + js.Serialize(new Dictionary<string, object>
                {
                    ["path"] = final, ["rel"] = rel, ["size"] = new FileInfo(final).Length, ["encoder"] = (kind == "stitch" && copy) ? "copy" : ffEncoder,
                }));
            }
            catch (Exception ex) { SttPost("ff:err:" + id + ":" + Inner(ex).Replace('\n', ' ')); }
            finally { if (part != null) try { File.Delete(part); } catch { } }
        }

        /// <summary>A number from the page's JSON (never through the PC's own number format, which may use commas).</summary>
        private static double D(Dictionary<string, object> d, string k)
        {
            if (d != null && d.TryGetValue(k, out object v) && v != null)
                try { return Convert.ToDouble(v, CultureInfo.InvariantCulture); } catch { }
            return 0;
        }
    }
}
