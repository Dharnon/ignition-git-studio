import "./styles/gitStudio.css";
import { GitStudioApp } from "./App";

/**
 * Ignition 8.3 Gateway WebUI SystemJS/UMD entry.
 * The Gateway page host resolves the exported React component named by
 * Constants.WEB_UI_COMPONENT_NAME ("GitStudioApp"). React / ReactDOM are
 * provided by the Gateway as SystemJS externals and are NOT bundled.
 */
export { GitStudioApp } from "./App";
export default GitStudioApp;
