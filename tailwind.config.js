/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{ts,tsx}"],
  theme: {
    extend: {
      colors: {
        paper: {
          DEFAULT: "#F7F4EE",
          raised: "#FFFDF9",
          sunken: "#EFEBE2",
          line: "#DED8CB",
        },
        ink: {
          DEFAULT: "#23231F",
          soft: "#4A4A42",
          muted: "#5C5B53",
          faint: "#6F6E65",
        },
        teal: {
          DEFAULT: "#2F6159",
          deep: "#1F4A43",
          soft: "#E3EDE9",
          line: "#A9C4BC",
        },
        clay: {
          DEFAULT: "#A8543C",
          soft: "#F6E5DE",
        },
      },
      fontFamily: {
        display: ["Iowan Old Style", "Palatino Linotype", "Palatino", "Georgia", "serif"],
        sans: [
          "Inter",
          "-apple-system",
          "BlinkMacSystemFont",
          "Segoe UI",
          "Roboto",
          "Helvetica Neue",
          "Arial",
          "sans-serif",
        ],
      },
      boxShadow: {
        card: "0 1px 2px rgba(35, 35, 31, 0.04), 0 8px 24px rgba(35, 35, 31, 0.05)",
        lift: "0 2px 4px rgba(35, 35, 31, 0.06), 0 16px 40px rgba(35, 35, 31, 0.09)",
      },
      borderRadius: {
        xl2: "1.25rem",
      },
      maxWidth: {
        app: "68rem",
      },
    },
  },
  plugins: [],
};
