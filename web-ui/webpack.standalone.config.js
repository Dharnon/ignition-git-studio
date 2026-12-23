const fs = require("fs");
const path = require("path");

class EmitStandaloneHtmlPlugin {
  apply(compiler) {
    compiler.hooks.afterEmit.tap("EmitStandaloneHtmlPlugin", () => {
      const outDir = path.resolve(__dirname, "dist-standalone");
      const html = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Ignition Git Studio — Standalone Preview</title>
  <style>
    html, body, #root {
      margin: 0;
      padding: 0;
      width: 100%;
      height: 100%;
      background: #21272a;
    }
    .igs-root {
      height: 100vh !important;
      min-height: 100vh !important;
    }
  </style>
</head>
<body>
  <div id="root"></div>
  <script src="./standalone.js"></script>
</body>
</html>
`;
      fs.writeFileSync(path.join(outDir, "index.html"), html, "utf8");
    });
  }
}

module.exports = {
  entry: "./src/standalone.tsx",
  output: {
    path: path.resolve(__dirname, "dist-standalone"),
    filename: "standalone.js",
    clean: true,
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
  plugins: [new EmitStandaloneHtmlPlugin()],
  // Preview-only bundle: it inlines react-dom, which the vendored minifier in webpack 5.114
  // (minimizer-webpack-plugin 5.16 / terser 5.51) miscompiles into a root that never renders.
  // The Gateway UMD bundle (webpack.config.js) keeps React external and stays minified.
  optimization: {
    minimize: false,
  },
  performance: {
    hints: false,
  },
};
