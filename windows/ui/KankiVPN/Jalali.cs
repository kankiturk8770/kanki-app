using System;
using System.Globalization;

namespace KankiVPN
{
    /// <summary>Dates and digits as the Android app shows them (PanelTime.jalali, Persian digits).</summary>
    public static class Jalali
    {
            static readonly PersianCalendar Cal = new();

        /// <summary>1.50: the date only, English digits (PanelTime.dateShown): «1405/10/04», in English «4 Jan 2027».</summary>
        public static string DateOnly(long unix)
        {
            var t = DateTimeOffset.FromUnixTimeSeconds(unix).ToLocalTime().DateTime;
            if (!Strings.Persian) return t.ToString("d MMM yyyy", CultureInfo.InvariantCulture);
            return string.Format(CultureInfo.InvariantCulture, "{0:0000}/{1:00}/{2:00}", Cal.GetYear(t), Cal.GetMonth(t), Cal.GetDayOfMonth(t));
        }

        /// <summary>Latin digits to Persian ones in Persian mode.</summary>
        public static string Fa(string s)
        {
            if (!Strings.Persian) return s;
            var c = s.ToCharArray();
            for (var i = 0; i < c.Length; i++)
                if (c[i] >= '0' && c[i] <= '9') c[i] = (char)('۰' + (c[i] - '0'));
            return new string(c);
        }
    }
}
