using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Speech.Recognition;
using System.Text;
using System.Threading;

namespace LectureCam
{
    /// <summary>
    /// Transcripts with Windows' built-in, offline speech recognition (System.Speech / SAPI dictation), or Whisper (Whisper.cs).
    /// The page sends 16 kHz mono 16-bit sound in chunks; the host writes a WAV file, recognises it on a
    /// background thread and sends back timed text pieces. Nothing leaves the PC.
    ///
    /// Page → host:  stt:langs?   stt:begin:ID:LANG   stt:words:ID:BASE64   stt:nogpu:ID   stt:data:ID:BASE64   stt:end:ID   stt:cancel:ID
    /// Host → page:  stt:langs:JSON   stt:prog:ID:PERCENT   stt:seg:ID:STARTMS:ENDMS:TEXT   stt:info:ID:TEXT   stt:done:ID   stt:err:ID:MESSAGE
    /// </summary>
    public partial class MainForm
    {
        private sealed class SttJob { public string Id, Lang, Path, Words; public bool NoGpu; public FileStream File; public long Bytes; public volatile bool Cancel; public SpeechRecognitionEngine Engine; }
        private readonly Dictionary<string, SttJob> sttJobs = new Dictionary<string, SttJob>();

        private void SttPost(string s)
        {
            try { BeginInvoke((Action)(() => { try { web.CoreWebView2?.PostWebMessageAsString(s); } catch { } })); } catch { }
        }

        private static string Json(string s) => "\"" + (s ?? "").Replace("\\", "\\\\").Replace("\"", "\\\"") + "\"";

        private void OnSpeechMessage(string msg)
        {
            try
            {
                if (OnPackMessage(msg)) return;   // Whisper packs (Whisper.cs)
                if (msg == "stt:langs?")
                {
                    var list = new List<string>();
                    try { AddWhisperLangs(list); } catch { }
                    try
                    {
                        foreach (var r in SpeechRecognitionEngine.InstalledRecognizers())
                            list.Add("{\"id\":" + Json(r.Culture.Name) + ",\"name\":" + Json(r.Culture.DisplayName) + "}");
                    }
                    catch { }
                    SttPost("stt:langs:[" + string.Join(",", list.Distinct()) + "]");
                    return;
                }
                string[] p = msg.Split(new[] { ':' }, 4);
                if (p.Length < 3) return;
                string kind = p[1], id = p[2];
                if (kind == "begin")
                {
                    var j = new SttJob { Id = id, Lang = p.Length > 3 ? p[3] : "" };
                    j.Path = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "lecturecam-stt-" + Guid.NewGuid().ToString("N") + ".wav");
                    j.File = new FileStream(j.Path, FileMode.Create, FileAccess.ReadWrite);
                    j.File.Write(WavHeader(0), 0, 44);
                    lock (sttJobs) sttJobs[id] = j;
                }
                else if (kind == "nogpu")   // Whisper on the processor only (the graphics card is turned off in Transcript)
                {
                    SttJob j; lock (sttJobs) sttJobs.TryGetValue(id, out j);
                    if (j != null) j.NoGpu = true;
                }
                else if (kind == "words" && p.Length > 3)   // names and terms to expect (Whisper's prompt)
                {
                    SttJob j; lock (sttJobs) sttJobs.TryGetValue(id, out j);
                    if (j != null) try { j.Words = Encoding.UTF8.GetString(Convert.FromBase64String(p[3])); } catch { }
                }
                else if (kind == "data" && p.Length > 3)
                {
                    SttJob j; lock (sttJobs) sttJobs.TryGetValue(id, out j);
                    if (j == null || j.File == null) return;
                    byte[] b = Convert.FromBase64String(p[3]);
                    j.File.Write(b, 0, b.Length);
                    j.Bytes += b.Length;
                }
                else if (kind == "end")
                {
                    SttJob j; lock (sttJobs) sttJobs.TryGetValue(id, out j);
                    if (j == null || j.File == null) return;
                    j.File.Seek(0, SeekOrigin.Begin);
                    j.File.Write(WavHeader(j.Bytes), 0, 44);
                    j.File.Dispose();
                    j.File = null;
                    var t = new Thread(() => Recognise(j)) { IsBackground = true, Name = "speech" };
                    t.Start();
                }
                else if (kind == "cancel")
                {
                    SttJob j; lock (sttJobs) sttJobs.TryGetValue(id, out j);
                    if (j == null) return;
                    j.Cancel = true;
                    try { j.Engine?.RecognizeAsyncCancel(); } catch { }
                    if (j.File != null) { try { j.File.Dispose(); } catch { } j.File = null; Cleanup(j); }
                }
            }
            catch (Exception ex)
            {
                string[] p = msg.Split(':');
                if (p.Length > 2) SttPost("stt:err:" + p[2] + ":" + ex.Message);
            }
        }

        private void Recognise(SttJob j)
        {
            try
            {
                if (j.Lang != null && j.Lang.StartsWith("w:")) { RecogniseWhisper(j); return; }   // Whisper.cs
                var all = SpeechRecognitionEngine.InstalledRecognizers();
                if (all.Count == 0) throw new Exception("No speech recognition language is installed in Windows. Add one in Windows Settings › Time & language › Speech, then try again.");
                RecognizerInfo info = all.FirstOrDefault(r => string.Equals(r.Culture.Name, j.Lang, StringComparison.OrdinalIgnoreCase))
                                      ?? all.FirstOrDefault(r => r.Culture.TwoLetterISOLanguageName == CultureInfo.CurrentUICulture.TwoLetterISOLanguageName)
                                      ?? all[0];
                double totalMs = j.Bytes / 32.0;   // 16 000 samples × 2 bytes per second
                using (var eng = new SpeechRecognitionEngine(info))
                using (var done = new ManualResetEvent(false))
                {
                    j.Engine = eng;
                    eng.LoadGrammar(new DictationGrammar());
                    eng.SetInputToWaveFile(j.Path);
                    eng.SpeechRecognized += (s, e) =>
                    {
                        var a = e.Result?.Audio;
                        string text = (e.Result?.Text ?? "").Replace("\r", " ").Replace("\n", " ").Trim();
                        if (a == null || text.Length == 0) return;
                        long st = (long)a.AudioPosition.TotalMilliseconds, en = st + (long)a.Duration.TotalMilliseconds;
                        SttPost("stt:seg:" + j.Id + ":" + st + ":" + en + ":" + text);
                    };
                    Exception failure = null;
                    eng.RecognizeCompleted += (s, e) => { if (e.Error != null) failure = e.Error; done.Set(); };
                    eng.RecognizeAsync(RecognizeMode.Multiple);
                    while (!done.WaitOne(1000))
                    {
                        if (j.Cancel) { try { eng.RecognizeAsyncCancel(); } catch { } }
                        try { SttPost("stt:prog:" + j.Id + ":" + (int)Math.Min(99, eng.AudioPosition.TotalMilliseconds * 100 / Math.Max(1, totalMs))); } catch { }
                    }
                    j.Engine = null;
                    if (j.Cancel) SttPost("stt:err:" + j.Id + ":cancelled");
                    else if (failure != null) SttPost("stt:err:" + j.Id + ":" + failure.Message);
                    else SttPost("stt:done:" + j.Id + ":" + info.Culture.DisplayName);
                }
            }
            catch (Exception ex)
            {
                SttPost("stt:err:" + j.Id + ":" + ex.Message);
            }
            finally { Cleanup(j); }
        }

        private void Cleanup(SttJob j)
        {
            lock (sttJobs) sttJobs.Remove(j.Id);
            try { File.Delete(j.Path); } catch { }
        }

        private static byte[] WavHeader(long data)
        {
            var b = new byte[44];
            using (var w = new BinaryWriter(new MemoryStream(b)))
            {
                w.Write(Encoding.ASCII.GetBytes("RIFF")); w.Write((int)Math.Min(int.MaxValue, 36 + data)); w.Write(Encoding.ASCII.GetBytes("WAVE"));
                w.Write(Encoding.ASCII.GetBytes("fmt ")); w.Write(16); w.Write((short)1); w.Write((short)1); w.Write(16000); w.Write(32000); w.Write((short)2); w.Write((short)16);
                w.Write(Encoding.ASCII.GetBytes("data")); w.Write((int)Math.Min(int.MaxValue, data));
            }
            return b;
        }
    }
}
