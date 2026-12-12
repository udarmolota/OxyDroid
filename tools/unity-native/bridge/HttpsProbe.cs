using System;
using System.Net;
using System.Net.Security;
using System.Reflection;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using UnityEngine;

namespace OxyDroid
{
    // Diagnostic for the Klei servers (GitHub issue #6): every HTTPS request of the game fails with
    // "The SSL connection could not be established, see inner exception", and the game logs only that
    // outer line. Once per launch, a few seconds in and off the main thread, this makes its own HEAD
    // requests with the same managed TLS stack and logs, as "OXYDROID https:" lines in the game's log:
    // the TLS provider, each exception of the chain, and what the certificate check saw. A request the
    // check refused is retried once accepting any certificate, which tells a validation failure (no
    // trusted roots) from a handshake that fails by itself. Only these requests: nothing of the game's
    // own networking is changed. Nothing personal is logged, only the servers' public certificates.
    static class HttpsProbe
    {
        static readonly string[] Urls =
        {
            "https://games-feedback.klei.com/",
            "https://accounts.klei.com/",
            "https://store.steampowered.com/",   // not Klei: whether HTTPS fails everywhere
        };

        const int TimeoutMs = 15000;

        public static void Start()
        {
            try
            {
                new Thread(Run) { IsBackground = true, Name = "OxyDroidHttpsProbe" }.Start();
            }
            catch (Exception e)
            {
                Log("not started: " + Chain(e));
            }
        }

        static void Run()
        {
            try
            {
                Thread.Sleep(5000);   // out of the way of the game's start
                Log("TLS provider " + TlsProvider() + ", protocols " + ServicePointManager.SecurityProtocol
                    + ", MONO_TLS_PROVIDER=" + (Environment.GetEnvironmentVariable("MONO_TLS_PROVIDER") ?? "(unset)"));
                foreach (string url in Urls)
                {
                    string check = Probe(url, false);
                    // The check ran and refused the certificate: does the connection work without it?
                    if (check != null && !check.StartsWith("None", StringComparison.Ordinal))
                        Probe(url, true);
                }
                Log("done");
            }
            catch (Exception e)
            {
                Log("failed: " + Chain(e));
            }
        }

        /// <summary>One HEAD request; returns what the certificate check saw, null if it never ran.</summary>
        static string Probe(string url, bool acceptAny)
        {
            string label = url + (acceptAny ? " (any certificate accepted)" : "");
            string seen = null;
            try
            {
                var request = (HttpWebRequest)WebRequest.Create(url);
                request.Method = "HEAD";
                request.Timeout = TimeoutMs;
                request.ReadWriteTimeout = TimeoutMs;
                request.AllowAutoRedirect = false;
                request.ServerCertificateValidationCallback = (sender, cert, chain, errors) =>
                {
                    seen = Describe(cert, chain, errors);
                    return acceptAny || errors == SslPolicyErrors.None;
                };
                using (var response = (HttpWebResponse)request.GetResponse())
                    Log(label + ": OK, HTTP " + (int)response.StatusCode + "; certificate check: " + (seen ?? "not called"));
            }
            catch (WebException e) when (e.Response is HttpWebResponse r)
            {
                // An HTTP error status still means TLS worked.
                Log(label + ": TLS OK, HTTP " + (int)r.StatusCode + "; certificate check: " + (seen ?? "not called"));
                r.Close();
            }
            catch (WebException e)
            {
                Log(label + ": FAILED, status " + e.Status + "; certificate check: " + (seen ?? "never reached")
                    + "\n  " + Chain(e));
            }
            catch (Exception e)
            {
                Log(label + ": FAILED; certificate check: " + (seen ?? "never reached") + "\n  " + Chain(e));
            }
            return seen;
        }

        static string Describe(X509Certificate cert, X509Chain chain, SslPolicyErrors errors)
        {
            var sb = new StringBuilder(errors.ToString());
            if (cert != null) sb.Append(", server ").Append(cert.Subject);
            if (chain != null)
            {
                sb.Append(", chain ").Append(chain.ChainElements.Count).Append(" certificate(s)");
                foreach (X509ChainStatus s in chain.ChainStatus)
                    sb.Append(", ").Append(s.Status).Append(" (").Append((s.StatusInformation ?? "").Trim()).Append(')');
                if (chain.ChainElements.Count > 0)
                    sb.Append(", root ").Append(chain.ChainElements[chain.ChainElements.Count - 1].Certificate.Subject);
            }
            return sb.ToString();
        }

        // Each exception of the chain, outermost first; the innermost one with the top of its stack.
        static string Chain(Exception e)
        {
            var sb = new StringBuilder();
            Exception last = e;
            for (Exception x = e; x != null; x = x.InnerException)
            {
                if (sb.Length > 0) sb.Append("\n  <- ");
                sb.Append(x.GetType().FullName).Append(": ").Append(x.Message)
                  .Append(" [0x").Append(x.HResult.ToString("x8")).Append(']');
                last = x;
            }
            string stack = last.StackTrace;
            if (!string.IsNullOrEmpty(stack))
            {
                string[] lines = stack.Split('\n');
                for (int i = 0; i < lines.Length && i < 6; i++) sb.Append("\n     ").Append(lines[i].Trim());
            }
            return sb.ToString();
        }

        // Mono's TLS provider (Mono.Security.Interface), by reflection: no reference to Mono.Security.
        static string TlsProvider()
        {
            try
            {
                Type factory = Type.GetType("Mono.Security.Interface.MonoTlsProviderFactory, Mono.Security");
                MethodInfo get = factory?.GetMethod("GetProvider", BindingFlags.Public | BindingFlags.Static, null, Type.EmptyTypes, null);
                object provider = get?.Invoke(null, null);
                if (provider == null) return "unknown";
                object name = provider.GetType().GetProperty("Name")?.GetValue(provider, null);
                return (name ?? "?") + " (" + provider.GetType().FullName + ")";
            }
            catch (Exception e)
            {
                return "unknown (" + (e.InnerException ?? e).GetType().Name + ": " + (e.InnerException ?? e).Message + ")";
            }
        }

        static void Log(string line)
        {
            Debug.Log("OXYDROID https: " + line);
        }
    }
}
