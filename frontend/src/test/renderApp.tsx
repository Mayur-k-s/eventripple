import { render } from "@testing-library/react";
import { RouterProvider, createMemoryRouter } from "react-router-dom";
import { App } from "../App";
import { AuthProvider } from "../auth/AuthContext";

export function renderWithDataRouter(initialPath = "/live") {
  const router = createMemoryRouter(
    [
      {
        path: "*",
        element: (
          <AuthProvider>
            <App />
          </AuthProvider>
        ),
      },
    ],
    { initialEntries: [initialPath] },
  );

  const utils = render(<RouterProvider router={router} />);
  return { ...utils, router };
}
