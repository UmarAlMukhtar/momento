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
          DEFAULT: "#F6F7FA",
          raised: "#FFFFFF",
          sunken: "#EDF0F5",
          line: "#D7DEE9",
        },
        ink: {
          DEFAULT: "#182033",
          soft: "#35425A",
          muted: "#526078",
          faint: "#637089",
        },
        teal: {
          DEFAULT: "#294BC5",
          deep: "#1C369F",
          soft: "#E9EEFC",
          line: "#B9C7EF",
        },
        clay: {
          DEFAULT: "#A23D2B",
          soft: "#FBEAE5",
        },
      },
      fontFamily: {
        display: [
          "Avenir Next",
          "Avenir",
          "Segoe UI",
          "Roboto",
          "Helvetica Neue",
          "Arial",
          "sans-serif",
        ],
        sans: [
          "Avenir Next",
          "Avenir",
          "Segoe UI",
          "Roboto",
          "Helvetica Neue",
          "Arial",
          "sans-serif",
        ],
      },
      boxShadow: {
        card: "0 1px 2px rgba(24, 32, 51, 0.04), 0 10px 30px rgba(24, 32, 51, 0.055)",
        lift: "0 2px 4px rgba(24, 32, 51, 0.06), 0 18px 46px rgba(24, 32, 51, 0.11)",
        nav: "0 -8px 24px rgba(24, 32, 51, 0.06)",
      },
      borderRadius: {
        xl2: "1.125rem",
      },
      maxWidth: {
        app: "78rem",
        reading: "44rem",
      },
    },
  },
  plugins: [],
};
