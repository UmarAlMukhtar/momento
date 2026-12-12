/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{ts,tsx}"],
  theme: {
    extend: {
      screens: {
        wide: "900px",
      },
      colors: {
        paper: {
          DEFAULT: "#171310",
          raised: "#221C17",
          sunken: "#100D0B",
          line: "#3A3128",
          field: "#7A6958",
        },
        ink: {
          DEFAULT: "#F4EFE6",
          soft: "#D8CFC1",
          muted: "#A99E8F",
          faint: "#95887B",
        },
        teal: {
          DEFAULT: "#D47443",
          deep: "#F0A06D",
          soft: "#35251C",
          line: "#684530",
        },
        olive: {
          DEFAULT: "#8C9272",
          soft: "#292C22",
          line: "#4D513E",
        },
        clay: {
          DEFAULT: "#E0785E",
          soft: "#3A211B",
        },
      },
      fontFamily: {
        display: [
          "Avenir Next",
          "Avenir",
          "Helvetica Neue",
          "Segoe UI",
          "Roboto",
          "Arial",
          "sans-serif",
        ],
        sans: [
          "Avenir Next",
          "Avenir",
          "Helvetica Neue",
          "Segoe UI",
          "Roboto",
          "Arial",
          "sans-serif",
        ],
      },
      boxShadow: {
        card: "0 1px 0 rgba(244, 239, 230, 0.04), 0 22px 60px rgba(0, 0, 0, 0.28)",
        lift: "0 2px 0 rgba(244, 239, 230, 0.05), 0 34px 90px rgba(0, 0, 0, 0.45)",
        nav: "0 -16px 40px rgba(0, 0, 0, 0.28)",
      },
      borderRadius: {
        xl2: "1.5rem",
      },
      maxWidth: {
        app: "46rem",
        reading: "44rem",
      },
    },
  },
  plugins: [],
};
