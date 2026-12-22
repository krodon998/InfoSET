import type { ComponentPropsWithRef } from "react";

export default function Logo(props: ComponentPropsWithRef<"svg">) {
  return (
    <svg viewBox="0 0 64 64" fill="none" stroke="currentColor" {...props}>
      <g transform="rotate(-22 32 32)">
        <circle cx="32" cy="32" r="17" strokeWidth="2.5" />
        <ellipse cx="32" cy="32" rx="29" ry="8" strokeWidth="1.5" />
        <circle cx="55" cy="27" r="3" fill="currentColor" />
      </g>
    </svg>
  );
}
