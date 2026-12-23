const path = require("path");
const { DefinePlugin } = require("webpack");

module.exports = {
  entry: "./src/index.ts",
  output: {
    path: path.resolve(__dirname, "build/generated-resources/mounted"),
    filename: "gitStudio.js",
    library: "gitStudio",
    libraryTarget: "umd",
    umdNamedDefine: true,
    globalObject: "this",
    clean: true,
  },
  // Eliminate the standalone API hook from the Gateway bundle.
  plugins: [new DefinePlugin({ "window.__IGS_MOCK_API__": "undefined" })],
  externals: {
    react: "react",
    "react-dom": "react-dom",
  },
  resolve: {
    extensions: [".ts", ".tsx", ".js", ".jsx"],
  },
  module: {
    rules: [
      {
        test: /\.tsx?$/,
        use: [
          {
            loader: "ts-loader",
            options: {
              configFile: path.resolve(__dirname, "tsconfig.json"),
            },
          },
        ],
        exclude: /node_modules/,
      },
      {
        test: /\.css$/,
        use: ["style-loader", "css-loader"],
      },
    ],
  },
  performance: {
    hints: false,
  },
};
