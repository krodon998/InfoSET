import type { ComponentPropsWithRef } from "react";

export default function Logo(props: ComponentPropsWithRef<"img">) {
  return <img src="/infoset.png" alt="InfoSET" {...props} />;
}
